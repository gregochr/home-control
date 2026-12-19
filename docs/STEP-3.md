# Step 3: hue-service

Status: **plan v2.1** (2026-12-06), revised after three adversarial reviews and a refuter: fit with the merged platform and PLAN;
Hue CLIP v2, JDK TLS and HTTP, and security; and buildability, gates and proportionality. The review log is at the
end. It turns `docs/PLAN.md` §6 (hue-service), §4 (configuration), §9 (operations) and step 3 of §10 into PRs Sonnet
can build. Where this file and PLAN disagree, PLAN is updated in the same PR as this file.

## Scope and split

Step 3 builds the first device service on the platform. It lands as **five PRs**, in order; each depends on the
one before.

| PR | Contents |
|---|---|
| **3a.1** | `hue-service` as a plain jar module, and the first half of the **bridge client** (Spring-free): TLS trust, HTTP calls with typed results and overall deadlines, the spacing limiter, the CLIP v2 model, the resource cache with delta merging, and the sanitised fixtures |
| **3a.2** | The second half of the bridge client: the SSE parser, the event-stream loop with buffer-then-resync, the liveness probe, reconciliation, and the `BridgeStatusListener` seam |
| **3b** | The **service**: Spring Boot packaging, keys and pins, the catalogue and overlap map, reported state and the `FamilyProjection`, the command specs, controllers and executor (on, off, toggle, light, recall, all-off), `GET /v1/catalogue`, configuration and the app-key file, springdoc with the committed `openapi.json` and its drift test, `openapi-diff` in CI, and the image build-only matrix |
| **3c** | **Snapshot and restore** (PLAN §6.6) |
| **3d** | **Operations**: the publish-and-attest image job, compose, `scripts/deploy.sh` per PLAN §9, `docs/SETUP.md` additions, the first deploy and the hardware checks, whose results go into PLAN §6 |

3a.1 and 3a.2 have no Spring and no endpoints. 3b wires the client into the starter. 3c is separate because it is
the only per-light code and the only multi-call command. 3d needs the owner.

## TLS roots: done before this plan merged

- **Only the legacy root ships.** `C=NL, O=Philips Hue, CN=root-bridge`, ECDSA P-256, valid 2017-01-01 to
  2038-01-19, SHA-256 fingerprint
  `F0:BD:8E:65:09:E8:2F:77:4D:63:BC:00:9D:53:88:C9:69:FE:3D:CF:7D:6D:54:1D:63:51:B7:2B:89:8D:8A:CF`.
  - Taken from the public OpenHue mirror (`openhue/openhue-go`, `certs.go`, which cites Signify's developer page).
  - **Verified on 2026-12-06** on `dockermacmini`: `openssl verify -CAfile` passes for the bridge's own leaf
    (with and without SNI). So it is the CA that signed this bridge's certificate, whatever the source. The leaf
    stayed in the private folder.
  - The leaf this root must accept: EC P-256, `basicConstraints` critical `CA:FALSE`, `keyUsage` critical
    `digitalSignature`, `extendedKeyUsage` `serverAuth`, AKI and SKI present, **no SAN**, CN = bridge ID in
    lowercase, `notAfter` 2038-01-19.
- **The newer "Hue Root CA 01" does not ship** (this reverses PLAN §6.5's "both roots ship"). Bridges that use it
  (Bridge Pro) chain through an intermediate that Signify doesn't publish and the bridge doesn't send. The root
  alone would verify nothing real (openHAB reached the same conclusion, openhab-addons PR #19401). If a firmware
  update moves this bridge to the new chain, the service reports `tlsFailed` and logs the leaf's SPKI hash, and the
  owner sets `hue.tls.pin-sha256` (SETUP.md). Its fingerprint is recorded in PLAN §6.5 for reference only:
  `D8:B8:94:48:B2:AF:8E:16:76:18:5A:C0:72:19:EE:9D:CB:C8:F0:1C:12:2A:02:6A:2A:4B:7B:5C:FE:03:28:B8`.
- Opus supplies the PEM to Sonnet in the 3a.1 brief. It is committed as
  `hue-service/src/main/resources/hue/ca/root-bridge.pem`.

## Module layout

`hue-service`, `<finalName>app</finalName>`, added to the parent's `<modules>`. In 3a it is a plain jar, with no
`spring-boot-maven-plugin`. 3b adds the plugin, `HueServiceApplication` and the image-matrix entry. Packages under
`org.gregochr.home.hue`:

| Package | Contents | May depend on | PIT |
|---|---|---|---|
| `bridge` | The bridge client | JDK, Jackson 3, `platform-core` (time, liveness, `DeviceText`, problems) | yes |
| `catalogue` | Keys, pins, the catalogue, the overlap map, reported-state projection | `bridge`, `platform-core` | yes |
| `command` | Command specs, validation, the executor, snapshot and restore | `bridge`, `catalogue`, `platform-core` | yes |
| `api` | Controllers and request bodies | everything, and Spring | excluded by the existing `*.api.*` rule |
| `config` | `HueProperties`, the app-key loader, the Spring wiring | everything, and Spring | excluded by the existing `*.config.*` rule |

- The existing PIT exclusions (`org.gregochr.home.*.config.*`, `*.api.*`) already cover the Spring packages, so
  **the pom's PIT configuration doesn't change**. `api` and `config` are covered by tests tagged `spring`, as in
  the starter.
- **`api` and `config` stay thin** (DEVELOPMENT.md: those exclusions are for wiring and controllers). Every rule
  lives in a plain class that PIT mutates, and `api` and `config` only delegate:
  - body validation (the `BigDecimal` scale, ranges and cross-field rules) lives in `command.Validation`;
  - the property rules (IP literal, bridge ID, pin formats, duplicate pins) live in `catalogue.PinRules` and
    `bridge.BridgeSettings`;
  - the app-key file rules (missing, unreadable, empty) live in `bridge.AppKeyFile`.

  Opus's diff review checks that no branch with a rule sits in `api` or `config`.
- **ArchUnit** (in the module's tests): nothing outside `api` and `config` imports Spring; `bridge` imports nothing
  from `catalogue`, `command`, `api` or `config`; nothing imports `org.gregochr.home.platform.web` except `api` and
  `config`.
- The bridge client uses its own Jackson 3 (`tools.jackson`) `ObjectMapper` that ignores unknown properties: the
  bridge adds fields between firmware versions.
- There is no `platform-common` module (the stale `platform-common/target` directory is deleted in 3a.1). Time is
  `platform-core`'s `Clock` and `Scheduler`, and its `testing` fixtures (`ManualClock`, `ManualScheduler`).

## Testing rules for every PR

- **No real waiting.** Every duration in the client is a constructor parameter, including the request deadline,
  body cap, backoff bounds, probe and reconciliation periods, buffer size and limiter spacing. Tests use small
  values on manual time.
- **No `Thread.sleep` in any test.** Cross-thread steps use `FakeBridge`'s latches ("stream connected", "request
  N received", "hold this response until released") and `ManualClock`. Shutdown is asserted with `join(timeout)`
  and a generous bound.
- **A wait seam.** 3a.1 adds `bridge.Waiter`: `awaitUntil(Condition, Instant)` in production (since the monotonic
  follow-up, `Waiter.awaitUntil(Condition, Deadline)`, see "Time" below), and a test
  implementation that parks the caller and records it, so a test can wait until N callers are parked before it
  advances `ManualClock`. Limiter tests rely on it and never race.
- **Every branch has a named test.** The 207 or `errors[]` handling, the buffer overflow restart and
  reconciliation's diff logging each have their own tests listed below, so coverage isn't found short late.
- **Seeded random, no jqwik.** jqwik isn't on the classpath, and this adds no dependency for it.
- **Mockito: no `any()`/`anyX()` matchers and no `lenient()`** (AGENTS.md). Use exact arguments and
  `verifyNoMoreInteractions`.
- **BouncyCastle** (`bcpkix-jdk18on`) in test scope only, its version a property in the parent pom (Boot doesn't
  manage it). Dependency-Check skips test scope.

## 3a.1: TLS, HTTP, limiter, model, cache

### TLS (PLAN §6.5)

- `BridgeTrust` is an `X509ExtendedTrustManager`. All three `checkServerTrusted` overloads do the same thing, and
  none does hostname or IP identification.
  1. **If `hue.tls.pin-sha256` is set**, the SHA-256 of the leaf's **SubjectPublicKeyInfo** must equal it. That
     survives the firmware re-issuing the certificate with the same key. Nothing else is checked, validity dates
     included. The pin is 64 hex characters, colons allowed, case ignored. Anything else fails startup.
  2. **Otherwise** the leaf must verify by `CertPathValidator` (PKIX) against the bundled root:
     - revocation off;
     - `PKIXParameters.setDate(clock.instant())`, so time comes from the injected `Clock`;
     - only the leaf in the path, because the bridge sends only the leaf. A longer chain is accepted if it
       verifies.
  3. The leaf's subject CN must equal `hue.bridge-id`, case ignored.
  - `checkClientTrusted` always throws. `getAcceptedIssuers` returns the root.
- **Why no hostname check.** An `X509ExtendedTrustManager` isn't wrapped by JSSE. HttpClient only sets endpoint
  identification to `HTTPS` on the engine, which this trust manager ignores, and it sends no SNI for an IP
  literal. So connecting to `bridge-ip` works without the JDK-wide `jdk.internal.httpclient.disableHostnameVerification`
  switch. That switch must not be set anywhere, and a test does a real handshake on `127.0.0.1` with it unset.
- **The root is checked by the build.** A test checks the bundled PEM's SHA-256 against the fingerprint above, so
  a swapped file fails the build. Production code has no way to add anchors. A package-private constructor takes
  them, for tests only.
- **On failure:**
  - Log once per distinct leaf, not per retry: the leaf's issuer and its SPKI SHA-256 (what a pin needs). Never
    log the subject (it holds the bridge ID).
  - Never put the subject in state, a problem's `detail`, or anything else the API returns.
  - Return `Unreachable(TLS)`. 3a.2 turns that into `tlsFailed` on the `BridgeStatusListener`, and clears it on a
    later successful handshake.
- **Tests.** BouncyCastle generates certificates at run time. The stand-ins copy the real ones' shape: EC P-256 and
  ecdsa-with-SHA256; root `basicConstraints` critical `CA:TRUE` and `keyUsage` critical
  `digitalSignature, keyCertSign, cRLSign`; leaf extensions as listed above. No private key is ever committed.
  Cases:
  - a stand-in leaf verifies;
  - a leaf from another CA fails;
  - the right CA with the wrong CN fails;
  - a CN differing only in case passes;
  - an expired leaf fails (by `ManualClock`);
  - a matching SPKI pin passes even with an unknown CA and an expired leaf;
  - a non-matching pin fails even with a good CA;
  - a malformed pin fails startup;
  - a full handshake against `FakeBridge` on `127.0.0.1`.

### HTTP calls

- Two `java.net.http.HttpClient`s, both HTTP/1.1, both with the `BridgeTrust` SSL context and a 2 s connect timeout:
  - **command**, for every PUT and GET;
  - **stream**, for the event stream only, with no request timeout.
- **The overall deadline, body included** (PLAN §3.3). On Java 25, `HttpRequest.timeout` covers only the response
  headers: the fix that extends it over the body, JDK-8208693, is in JDK 26. And the JDK resets its timer on its
  own internal retries. So the outer wait is the only real bound:
  - call `sendAsync` with a custom `BodySubscriber` that cancels its subscription once the body passes the cap (4
    MiB by default);
  - wait with `get(remaining, MILLISECONDS)` on **the future `sendAsync` returned**;
  - on timeout, call `cancel(true)` on that same future. Cancelling a dependent stage, such as one from
    `thenApply`, doesn't abort the exchange.
  - A test with a stalling `FakeBridge` (headers, then a body that never finishes) proves the call fails at the
    deadline with `device-timeout`. The fake then sees its socket closed, and the next call opens a new connection
    rather than reusing it.
  - A body over the cap fails as `device-error`.
- **Which deadline.** A call uses the earlier of its own (5 s) and the command's execution deadline.
- **HTTP deadlines run on real time.** `CompletableFuture.get` uses wall time, not `ManualClock`. So these tests use
  real deadlines of about 200 ms, and a stalled fake. That is the one exception to "manual time".
- **Mapping exceptions to results.** HttpClient wraps the cause, so unwrap `getCause()` chains and map:

  | Cause | Result |
  |---|---|
  | `java.net.ConnectException` | `Unreachable(CONNECT_REFUSED)` |
  | `java.net.NoRouteToHostException`, `UnresolvedAddressException`, `HttpConnectTimeoutException` | `Unreachable(NO_ROUTE)` |
  | `javax.net.ssl.SSLHandshakeException`, or any `SSLException` before the response | `Unreachable(TLS)` |
  | `IOException` with no response yet: EOF, "connection reset", "closed" | `Unreachable(RESET)` |
  | a 503 response | `Unreachable(BOOTING)` |
  | the outer deadline passing | `TimedOut` |
  | `HttpTimeoutException` (the header timeout) | `TimedOut` |

  Each row has a test.
- **The app key** is sent as `hue-application-key` on every request. It is a `String`, because
  `HttpRequest.Builder.header` needs one. Nothing in the client logs request headers.
  - A log-capture test runs at DEBUG and TRACE with the key `test-app-key-0000`. It asserts the key appears in no
    log line on success, TLS failure, timeout or a bridge error.
- **Typed results** (PLAN §6.2). Every call returns a sealed `BridgeResult<T>`:
  - `Ok(T body)`;
  - `BridgeErrors(int status, List<String> descriptions)`: any **non-empty `errors[]`, whatever the status** (200,
    207 or 4xx), or a 4xx or 5xx without a body. The executor maps them:
    - 404 → `unknown-resource`, and the cache is refreshed;
    - 400 → `invalid-request`;
    - 401 or 403 → `device-error` (the key was revoked); `BridgeHealth` logs it once per change of state, pointing
      to SETUP.md §4 "Making a new key, or revoking the old one";
    - anything else → `device-error`.
    Descriptions pass through `DeviceText` before they enter a problem's `detail`.
  - `RateLimited`, for a 429;
  - `Unreachable(Reason)`, where the reason is one of:
    - `CONNECT_REFUSED`;
    - `NO_ROUTE`;
    - `TLS`;
    - `RESET`: the connection was reset, or hit EOF before any response bytes;
    - `BOOTING`: the 503 the bridge sends while it starts;
  - `TimedOut`.
  No call is reduced to a boolean.
- **A stale pooled connection is retried once.** HttpClient pools HTTP/1.1 connections, and the bridge closes idle
  ones. A `RESET` before any response bytes is retried **once** at once on a new connection. A second `RESET` is a
  failure.
- **429 handling.** Retry after 250 ms, 500 ms, 1 s and 2 s, jittered ±20% (from an injected `RandomGenerator`),
  waiting through `Waiter` so tests run on manual time, and re-acquiring the limiter each time,
  until 5 s after the **call's first attempt** (the budget's end is a tick: a retry exactly at it is made, one past it
  is not, and a limiter wait is bounded by the budget's end plus one nanosecond, because the limiter's deadline is
  exclusive). Then the call fails with `rate-limited`.
  - PLAN §6.2 says "5 s since enqueue". It changes to the call's first attempt, the rule §6.6 already uses for
    restore, so time a command spent queued doesn't eat its retry budget. This also settles STEP-2's open point
    about a merged command's earlier `enqueuedAt`.

### Time: every deadline is on the monotonic ticker (H3 follow-up B)

Every elapsed-time or deadline measurement in `hue-service` is a `Deadline` (or a tick) on the platform's ticker
(`platform-core` `time.Deadline`, the starter's `homeTicker` bean), never on the wall clock, so an NTP step or a VM
resume cannot make a command, a limiter wait, a retry budget, the stream's liveness or its backoff end early, hang or
run long. The bridge client takes a `BridgeTime(clock, ticker, waiter, random)`; the clock in it is only for the dates a
certificate is checked against (`BridgeTransport` and its `DeadlineExchange` hold no clock). A deadline given to the client or the limiter must be on the same ticker instance (the
call refuses another with `IllegalArgumentException`, since two tickers' readings cannot be compared); in production
the command's `runDeadline()` and the client share the bean. What still reads the wall clock, on purpose: a snapshot's
`at` and the group's `snapshotAt` (timestamps people read), the certificate validity dates (`ChainPolicy`), and event
timestamps. After a host suspend (CLOCK_MONOTONIC stops while the host sleeps) Hue staleness and the loop's liveness
count from the resume.

### The limiter (PLAN §6.2)

- `BridgeLimiter.acquire(CallClass, Deadline deadline)`. `CallClass` is `GROUP` or `LIGHT`. The limiter keeps
  `nextAllowed`, a reading of the ticker (it starts at the reading the limiter was made at, never at zero, because a
  ticker may start anywhere, even negative). A caller takes a FIFO ticket and waits until it is first in line and
  `now - nextAllowed >= 0`. It then sets `nextAllowed = now + spacing` (1 s after a group call, 100 ms after a light
  call) and returns. There is no stored allowance, so an idle bridge allows no burst. The deadline is exclusive: a
  caller whose deadline is exactly the moment its turn comes fails, one a nanosecond later is granted at its turn.
- **FIFO by ticket**, not by lock fairness: a `ReentrantLock`, a `Condition`, a ticket queue, and waiting through
  `Waiter`.
- **The deadline.** A caller whose deadline passes leaves the line, the next ticket is signalled, and the call fails
  with `device-timeout`, `failedStep: limiter`. An interrupted caller leaves the line and rethrows.
- **Call classes.** A group call is any `grouped_light` or `scene` PUT, and any GET. A light call is a `light` PUT;
  only 3c makes them.
- **Tests,** on manual time with parked waiters:
  - group calls go out at most 1/s, light calls at most 10/s;
  - in a mix, each call's spacing is its own cost: after a group call a light call waits 1 s; after a light call a
    group call waits 100 ms;
  - an idle limiter grants no burst;
  - the spacing is a ticker delta: a step of the wall clock by an hour either way, while a caller waits, changes
    neither the spacing nor the exclusive deadline (`BridgeLimiterWallClockStepTest`);
  - FIFO holds across 5 parked threads;
  - a waiter whose deadline passes leaves, and the next proceeds;
  - an interrupted waiter leaves, and nothing hangs;
  - a seeded random sequence of 1,000 acquisitions never grants two calls closer than the first one's spacing.

### The CLIP v2 model and the cache

- **The records** hold only the fields v1 reads:
  - `Room` and `Zone`: id, `metadata.name`, `children`, `services`;
  - `GroupedLight`: id, `owner {rid, rtype}`, `on.on`, `dimming.brightness`;
  - `Scene`: id, `metadata.name`, `group {rid, rtype}`, `status.active` (`inactive`, `static` or
    `dynamic_palette`), and `actions[]` with their target and `on`/`dimming`;
  - `Light`: id, `owner`, `metadata.name`, `on`, and these when present:
    - `dimming`;
    - `color_temperature {mirek, mirek_valid, mirek_schema}`;
    - `color.xy`;
    - `gradient {points, mode}`;
    - `effects {status, effect_values}`;
  - `Device`: id, `metadata.name`, `services[]`;
  - `Bridge`: id, `bridge_id`.

  Unknown resource types and fields are ignored. Read-only fields (`gradient.points_capable`, `pixel_count`,
  `effects.status_values`, `effects_v2`) are never written back.
- **Group membership.** A **room's** `children` are devices, whose `services` include the lights. A **zone's**
  `children` are lights. The cache resolves both to a set of light ids per group.
- **Events carry partial deltas.** An `update` holds only the id, type, owner and the changed sub-objects. The
  cache keeps each resource as a JSON tree and **deep-merges** the event's `data` into it, then re-maps it to the
  record. Objects merge key by key, and arrays and scalars replace. An `add` inserts, and a `delete` removes.
  - A test sends an `update` with only `dimming` and sees `metadata.name` and `mirek_schema` unchanged.
- **`CacheView` is immutable.** Each batch (a resync, an event batch, a reconciliation) produces a new
  `CacheView`, published through a volatile field, so readers never lock. Listeners are told once per batch.
- **The bridge's identity is checked twice.** After each full read, `bridge.bridge_id` must equal `hue.bridge-id`
  (case ignored). If it doesn't, it counts as a TLS identity failure: `tlsFailed`, the cache isn't replaced, and
  the client backs off.

### Public surface for 3b

3a.1 exposes `BridgeClient`. Its methods, each returning a `BridgeResult`, are:
- `putGroupedLight(String id, JsonNode body, Deadline deadline)`;
- `recallScene(String id, JsonNode body, Deadline deadline)`;
- `putLight(String id, JsonNode body, Deadline deadline)`;
- `putLight(String id, Supplier<JsonNode> bodyAtSend, Deadline deadline)`, whose body is built when the limiter has
  given the call its turn (a restore's fade needs the time left then);
- `getAll(Deadline deadline)`;
- `getType(String type, Deadline deadline)`.

It also exposes `BridgeLimiter`, `BridgeCache` with `current()` returning a `CacheView`, and `CacheView` with typed
lookups: `rooms()`, `zones()`, `scenes()`, `lights()`, `groupedLight(ownerId)`, `lightsOf(groupId)` and `bridge()`.
The names may change if Checkstyle's metrics demand it, but the split may not.

### Fixtures

- Saved responses live under `src/test/resources/hue/fixtures/`, **sanitised**. Opus captures real responses on the
  box into the private folder and gives Sonnet, in the brief, only their **structure**: per type, the resource
  count, which optional fields appear, the shapes of `owner`, `children` and `services`, and one room, zone, scene
  and light with every value replaced. Sonnet writes the fixtures from that and the CLIP v2 shapes.
- **Only these resource types appear:** `room`, `zone`, `grouped_light`, `scene`, `light`, `device`, `bridge`.
  Never `geolocation`, `homekit`, `matter`, `zigbee_connectivity`, `device_software_update`, `entertainment` or
  `bridge_home` beyond its `grouped_light`.
- **Every value is fake:**
  - every id is a fixed fake UUID;
  - names are placeholders (`Room 1`, `Zone A`, `Scene 1`, `Light 1`);
  - `bridge_id` is `0000000000000000`.
- **A scan test** fails on anything else. It checks every fixture for:
  - a UUID not in the fake set;
  - a 6- or 8-octet hardware address (MAC or EUI-64, any separator);
  - a 16-hex-character string other than the fake bridge ID;
  - an `id_v1` path;
  - an IP address outside the RFC 5737 documentation ranges.

## 3a.2: event stream, probe and reconciliation

### Status seam

`BridgeStatusListener` is how the client reports its status. 3b implements it; 3a.2's tests assert on a recording
fake. It receives:
- `online(boolean)`;
- `tlsFailed(boolean)`;
- `keyRejected(boolean)`: the bridge answered a call 401 or 403. It is a flag, not offline: a refused key never
  takes the bridge offline. It is told on a change only. Each change to rejected logs **one** ERROR that points to
  `docs/SETUP.md` ("Making a new key, or revoking the old one") and never repeats while the key stays refused,
  whichever call meets it (the stream open, the full read, the probe or a command). `bridge/home.keyRejected`
  shows it. **Only a success (a 2xx or 207 answer) or a catch-up clears it.** A 429, a 404, a 503 (`BOOTING`), any
  other HTTP error, a timeout and an unreachable bridge are neutral: they neither set nor clear it, so a refused
  key interleaved with 429s does not flap, and 401, 429, 401 logs exactly one ERROR. A later refusal after a
  clearing logs again;
- `cacheChanged(CacheView)`.

**Online** means the stream has caught up (below) and no hard failure has happened since. A hard failure is:
- `CONNECT_REFUSED`, `NO_ROUTE` or `TLS`;
- a second `RESET`;
- **two consecutive** `TimedOut` results across any calls. Only calls that ran their **own full** deadline (5 s)
  count. A call cut short by a nearly expired command deadline doesn't count, and neither does a limiter-deadline
  failure (`failedStep: limiter`), so queue pressure never takes a healthy bridge offline.

A single timeout doesn't take the bridge offline.

**A 503 (`BOOTING`) while the bridge is believed online** also takes it offline and forces the stream to reconnect:
a call that lands while the bridge is booting sees the 503, and the old stream died with the bridge, so a 503 is not
proof that the stream is live. A reboot that falls wholly inside the 30 s between probes is never seen by a probe
and is left to reconciliation. Once the bridge is offline a 503 forces nothing more (the loop's backoff paces the
retries), and before the first catch-up it forces nothing. A **periodic** reconciliation forces a reconnect only
when a difference **persists**: a resource type that differed on the previous periodic run differs again on this
one. A single difference is normally an event still in flight when the read was made (a command, a scene recall or
an automation), and forcing on it would tear the stream down every period in a busy house. The topology run a 404
or a missing snapshot light starts forces at once, because something has already said the cache is wrong. Each
forced reconnect resyncs with a full read.

**A late result is ignored.** Every call that can feed the rules (the probe, a reconciliation read and a command's
call) notes `BridgeHealth.mark()` (the catch-up count plus the forced-reconnect count) before it starts and passes it
with its result to `record(result, since)`. If a catch-up has happened since, the stream has recovered while the call
was in flight; if the service has forced a reconnect since (reconciliation, or a hard failure), it tore its own
connections down while the call was in flight. Either way a result that would take the bridge offline or force a
reconnect (a 503, `CONNECT_REFUSED`, `NO_ROUTE`, `TLS`, `RESET` or a timeout) is dropped: it describes the bridge as it
was before, and acting on it would abort a healthy stream and make commands 503 until the next catch-up. A call that
begins after the forced reconnect is judged as normal, so a dead bridge is still found. The mark moves on twice per
forced reconnect: when it is forced, and again when the loop has finished ending the old session (the abort is
asynchronous), so a call that began during that teardown is stale too. An answer the bridge did give (a success or an
HTTP error) is still recorded. The stream's own calls are sequential with its catch-up and need no check.

**Any hard failure, whatever its source** (a command, the probe or the stream), reports `online(false)` and forces
the stream to reconnect at once (no backoff for the first attempt). `online(true)` comes **only** from the next
catch-up. That is the only way back to online, and it never needs a command to succeed, so the bridge can't stay
stuck offline.

### The event stream (PLAN §6.3)

- **One `EventStreamLoop`**, on a platform thread named `hue-events`: it blocks on I/O for hours, so it isn't a
  pooled virtual thread.
  - It registers a `LivenessRegistry` supplier that reads its last-progress tick. The loop updates that tick while
    it waits for data or a retry, and the supplier fails if it is older than 60 s of ticker time (so a forward step of
    the wall clock does not fail it).
- **Per connect:**
  1. Open `GET /eventstream/clip/v2` (`Accept: text/event-stream`) on the stream client, and **buffer** parsed
     events. The buffer is bounded (1,000 by default); an overflow closes the stream and restarts the sequence
     after backoff.
  2. `GET /clip/v2/resource` on the command client, through the limiter as a group call. Check the bridge's
     identity and replace the cache.
  3. Apply the buffered events in arrival order, then live ones as they arrive. Only now is the stream caught up,
     and only now is the listener told `online(true)`.
- **The SSE parser** handles:
  - multi-line `data:`;
  - comments (`: hi`);
  - `id:`;
  - blank-line dispatch;
  - `\r\n` and `\n` line ends.

  Each payload is a JSON array of `{type, data[]}`, and `update`, `add`, `delete` and `error` are handled. An
  `error` is logged and changes nothing. A malformed payload is logged (its size, never its body) and skipped. It
  never ends the loop.
- **Reconnect** with jittered backoff, from 1 s doubling to 60 s. The backoff resets after 60 s caught up. Both the
  pauses and the caught-up minute are measured on the ticker (`StreamControl`, `StreamSession.stayedCaughtUp`).
- **Liveness probe:** `GET /clip/v2/resource/bridge` every 30 s on the command client (a group call). Its
  results feed the hard-failure rules above, like any call's: the bridge sends no keep-alive (spike B5), so the
  probe is what notices a dead stream.
- **Reconciliation** every 5 minutes: `GET /clip/v2/resource/grouped_light` and `GET /clip/v2/resource/scene`,
  merged into the cache. Any difference is logged at INFO with the resource type and count, never names or ids, and
  forces the stream to reconnect only if the same resource type differed on the previous run too (a lone
  difference is usually an event in flight).
- **Shutdown.** The loop, probe and reconciliation stop before the queues drain, since they only feed state. The
  stream is closed by cancelling its body subscription.
- **Tests** run against `FakeBridge`, an in-process JDK `HttpsServer` with a BouncyCastle certificate. It serves the
  fixtures, records requests, has the latches above, and pushes events down an open stream:
  - an event pushed while the GET's response is held is applied after the GET and wins;
  - an event the GET already includes is harmless when replayed;
  - a buffer overflow restarts the sequence (buffer size 3 in the test);
  - a dropped connection reconnects after the backoff (manual time) and resyncs;
  - the backoff resets after a caught-up minute;
  - the probe: one failure doesn't take the bridge offline; two consecutive failures do and force a reconnect;
  - one hard failure from a command takes the bridge offline and forces a reconnect, and the catch-up brings it
    back online with no command involved;
  - a limiter-deadline failure and a call cut short by its command's deadline don't count towards two timeouts;
  - reconciliation fixes a value the stream never delivered, and logs the type and count;
  - multi-line `data`, comments and both line ends parse;
  - a malformed payload is skipped, and the next event still applies;
  - a `bridge_id` mismatch reports `tlsFailed` and keeps the old cache;
  - the liveness supplier fails when the loop stops making progress;
  - the loop stops within the `join` bound on shutdown.

## 3b: the service

### Packaging and the image

- `spring-boot-maven-plugin`, `HueServiceApplication` and the `ServiceDescriptor` bean (`hue`).
- The image workflow's **build-only** matrix (PLAN §9: `push: false`, `contents: read`) gains `hue-service`, with
  `--build-arg MODULE=hue-service PORT=8782`. Publishing comes in 3d. If no image workflow exists yet, 3b creates
  it with only the build job.

### Keys and pins (PLAN §3.1, §6.4, §11 Q3)

- **A derived key** comes from the device name:
  1. Unicode NFKD, then strip combining marks;
  2. lowercase;
  3. each run of characters outside `[a-z0-9]` becomes one `_`;
  4. strip a leading or trailing `_`.

  If the result is empty, starts with a digit or is over 32 characters, the resource has no derived key. That is
  logged at WARN once per resource id, and the resource is usable only through a pin.

  | Name | Key |
  |---|---|
  | `Guest room` | `guest_room` |
  | `Kid's Room 2` | `kid_s_room_2` |
  | `Café` | `cafe` |
  | `2nd floor` | none |
  | a 40-character name | none |
- **A scene key** is `<groupkey>_<scenekey>`: its room's or zone's key (derived or pinned), then the key derived
  from the scene's name (PLAN §6.4, O19). If that is over 32 characters, or two scenes produce the same key, each
  is unresolved unless pinned.
- **Collisions.** Two rooms, two zones or two lights that derive the same key are all unresolved unless pinned, and
  neither wins by order. `rooms/lounge` and `zones/lounge` can coexist.
- **Ids.** A resource's `id` in state and the catalogue is the first 16 hex characters of SHA-256 over
  `"hue:" + <Hue resource id>`. The raw UUID is never shown (PLAN §3.5).
- **A pin maps a key to that `id`.** The owner reads the `id` from `GET /v1/catalogue` and pins it, without ever
  seeing a raw Hue UUID:

  ```yaml
  hue:
    pins:
      rooms: {guest_room: "3f9a0c1d2e4b5a69"}
      zones: {bed1: "…"}
      scenes: {guest_room_movie: "…"}
      lights: {}
  ```

  - A pinned key replaces the derived one, so a pin also renames.
  - A pinned key wins a collision with a derived one, and the derived resource becomes unresolved.
  - A pin whose `id` matches nothing is listed in `bridge/home.unresolved` and logged. It doesn't fail startup,
    since the bridge may be offline.
  - These fail startup: two pins with the same `id` in one kind; two pins with the same key in one kind; a pinned
    key that isn't a valid `ResourceKey`; an `id` that isn't 16 hex characters.
- **Renames.** When a rebuild gives a resource (same Hue id) a new key:
  - log `INFO key changed kind=rooms from=<old> to=<new>`. Keys are public API; device names are never logged;
  - emit `catalogue-changed`, after every group's state is reported (PLAN §3.4, "Publish order"): the live groups'
    states, then the catalogue, then the gone states and `bridge/home`, then the occurrence.
- **PLAN §4.** The `rooms`, `zones` and `scenes` name maps are **replaced** by `pins`. PLAN §4 and
  `config.example.yaml` are rewritten in this PR, with placeholder ids.

### Registration: resources are never removed

The platform has no deregistration (`CommandQueues.register` throws on a second registration, and `StateStore` has
no remove). So:
- The service keeps the set of `ResourceId`s it has registered. On each catalogue rebuild it calls `register` for
  ids not in that set **before** it publishes the new catalogue, so a controller can never resolve a key the queues
  don't know yet.
- A key that disappears, because its group was deleted or renamed away, **stays registered**. Its reported state
  becomes `{"id": <last id>, "online": false, "gone": true}`, and nothing else.
- Commands to it get **404** from the hue controllers, which check the current catalogue before they enqueue (next
  section).
- If the key comes back (a rename back, or a re-created group), `gone` clears and the same registration is used.
- A restart clears gone keys.
- After a rename, `GET /v1/state` briefly shows two entries with the same `id`: the old key, gone, and the new one.
- `docs/API.md` (step 6) says that `gone: true` means "no longer on the bridge; it will disappear on restart".
- This is recorded in AGENTS.md's deliberate decisions. A platform `unregister` is not added in v1.

### The catalogue and the overlap map

- **The `Catalogue`** is rebuilt from each new `CacheView` and compared with the previous one. Any difference in:
  - the set of keys;
  - a name;
  - a scene's group;
  - a scene's level;
  - a light's membership;
  - the unresolved list;

  emits one `catalogue-changed` occurrence on `bridge/home` (PLAN §3.4).
- **`GET /v1/catalogue`** (a hue controller in `api`):

  ```json
  {"rooms":[{"key":"guest_room","id":"…","name":"…","lights":["…"]}],
   "zones":[…],
   "scenes":[{"key":"guest_room_movie","id":"…","name":"…","group":"rooms/guest_room","level":42.5}],
   "lights":[{"key":"…","id":"…","name":"…","rooms":["rooms/guest_room"],"zones":["zones/bed1"],
              "capabilities":["dimming","colour_temperature","colour","gradient","effects"]}],
   "unresolved":[{"kind":"scenes","id":"…","reason":"collision"}]}
  ```

  - It is served from the catalogue and never causes bridge traffic.
  - Names pass through `DeviceText`.
  - `level` is the mean of the scene's actions' brightness. An action that is off counts as 0. It is rounded to two
    decimals, and null if the scene has no actions.
  - Lights are catalogue entries only. In v1 they have no queue and no state, and they are not registered. Their
    keys exist so that a restore's `failedStep: light/<key>` names something the catalogue lists.
- **The overlap map.** Two groups overlap if their light sets intersect. `bridge/home` overlaps everything. The map
  is rebuilt with the catalogue.

### Reported state and the `FamilyProjection`

- **Rooms and zones** report:
  - `id`;
  - `online`: the bridge's online flag;
  - `gone`: present only when true;
  - `on`: from the group's `grouped_light`;
  - `brightness`: from the group's `grouped_light`, rounded to two decimals, or null without dimmable lights;
  - `activeScene`: the key of the one scene in the group whose `status.active` isn't `inactive`, or null if there
    is none or more than one;
  - from 3c, `snapshotAt`.
- **`bridge/home`** reports `id`, `online`, `tlsFailed`, `keyRejected`, `on` (from the `bridge_home` grouped_light),
  and `unresolved`, a sorted list of `"<kind>/<id>"` and pin keys. `keyRejected` is true while the bridge refuses
  the app key (HTTP 401 or 403): the key may have been revoked, and the owner makes a new one (SETUP.md §4,
  "Making a new key, or revoking the old one"). Like `snapshotAt`, it goes into `docs/API.md` in step 6.
- **Scenes are not resources.** They aren't registered and have no state. A scene appears in the catalogue and as
  a group's `activeScene`. Its recall URL is routed to its group's queue. This is a narrowing of PLAN §6.1, which
  is updated to match.
- **When state changes.** It changes only when a derived field changes (PLAN §3.4). A test feeds the same event
  twice and sees one `state` event.
- **The lighting family's value** uses the reported field names (PLAN §3.4): `{on, brightness?, activeScene?}`.
  - A scene recall's desired value is `{on: true, activeScene: <key>}`.
  - A partial `light` command's `desired(before)` merges into `before` rather than replacing it, and drops
    `activeScene`, as do `on`, `off` and `toggle`: after a manual change no scene is active. A null `before` (no report
    yet) is treated as `{}`.
  - Mirek is not in the value, because groups don't report it.
- **`settledBy`:**
  - `on` must match exactly;
  - `brightness`, when present in desired, must be within 0.5. For a group with an unreachable bulb the report may
    never match, and the 3 s cap is then the expected way settling ends;
  - `activeScene` is ignored, because the bridge may report the scene as `static` or as no scene after an
    adjustment;
  - otherwise the 3 s cap ends settling.
- **`all-off` on `bridge/home`** has the value `{on: false}`, which settles against `bridge/home.on`.
- **Overlapping groups.** When a command on a group succeeds, `clearSettling` is called on every group that overlaps
  it (PLAN §6.2).
- **`AvailabilityCheck`** (a bean): returns true ("known offline", so 503 at enqueue) when the bridge isn't online
  according to `BridgeStatusListener`. That includes before the stream first catches up.
- **`bridge/home` is registered at startup**, before any catalogue exists, and fed by `BridgeStatusListener`. Its
  `id` is null until the first full read. So `tlsFailed` and `online:false` show even when the bridge was never
  reachable.

### Commands and controllers

The hue controllers live in `api`. The starter provides only state, events and commands. Each command endpoint:
1. if the bridge is offline, or no catalogue has been built yet, throws 503 `device-offline` **before** any
   lookup, so a client never mistakes an unreachable bridge for a bad name. Otherwise it resolves the key through
   the current catalogue: an unknown or gone key is 404, and a scene resolves to its group's `ResourceId`;
2. validates the body, throwing `CommandRejectedException(INVALID_REQUEST)`;
3. calls `queues.enqueue(groupId, spec, clientId)`;
4. answers with `CommandResponses.respond(request, id)`, so `Prefer: wait` works.

A recall's outcome and events carry its **group's** resource, so `GET /v1/commands?resource=scenes/x` finds nothing.
`docs/API.md` says so in step 6.

The family is `lighting` on rooms and zones, and `all-off` on `bridge/home`.

| Command | Spec (PLAN §3.3) | Bridge call | Desired |
|---|---|---|---|
| `POST …/on` `{transitionMs?}` | covers `on`, `off` | `PUT grouped_light/{id}` `{on:{on:true}, dynamics?}` | `{on:true}` |
| `POST …/off` `{transitionMs?}` | covers everything in `lighting` | same, `on:false` | `{on:false}` |
| `POST …/toggle` `{transitionMs?}` | reads at run time; depends on `lighting`; a toggle pair cancels | on or off, from `desired` else `reported`, frozen at start | opposite of `before.on` |
| `PUT …/light` `{on?, brightness?, mirek?, transitionMs?}` | covers earlier `light` commands whose fields it includes; combines (below) | one `PUT grouped_light/{id}` with `on`, `dimming.brightness`, `color_temperature.mirek`, `dynamics.duration` | `before` merged with the fields set, plus `on:true` if brightness or mirek is set |
| `POST scenes/{scene}/recall` `{transitionMs?, brightness?, mode?}` | on the scene's group; covers `on`, `light` and earlier recalls | `PUT scene/{id}` `{recall:{action, duration?, dimming?}}` | `{on:true, activeScene}` |
| `POST bridge/home/all-off` `{transitionMs?}` | family `all-off`; covers earlier all-offs | sweep, then `PUT grouped_light/{bridge_home}` `{on:{on:false}, dynamics?}` | `{on:false}` |

- **A `light` with `on:false` is an `off`.** Validation already forbids brightness or mirek beside `on:false`, so
  the controller enqueues the `off` spec, with its `transitionMs`. It never combines with anything before it; like
  `off`, it covers everything in `lighting`. So `light {brightness:20}` then `light {on:false}` leaves only the off.
- **Combining.** It applies only to adjacent queued commands on one group, and never when the later one is an `off`:
  - `light` followed by `light` combines: the later command's fields win;
  - `on` followed by `light`, and `light` followed by `on`, combine into one `light`. The **later** command's
    explicit fields always win: `on` then `light {"on":false}` is an `off` that supersedes the `on` (above), `on` then `light {brightness}` is `light {on:true, brightness}`, and `light {…}` then `on` is that
    `light` with `on:true`. A test covers each direction, including `on:false` surviving;
  - the merged `transitionMs` is the **later** command's, or absent if the later one gave none. A fade the later
    caller didn't ask for is never inherited;
  - `combineWith` and `covers` are pure functions of their arguments, as `CommandSpec` requires.
- **Merging across an all-off** (accepted, and recorded in AGENTS.md).
  - Take a `light` accepted before an all-off that then merges with a `light` accepted after it. The merged entry
    takes the later sequence, so the all-off's sweep doesn't remove it, and the earlier fields run after the
    all-off.
  - That is accepted, because the later `light` turns the room back on anyway.
  - A test pins the behaviour.
- **Validation** (400 `invalid-request`):
  - `brightness` is a JSON **number** (scalar coercion off, so `"50"` is 400), 0 < b ≤ 100, with at most two
    decimal places. It is read as `BigDecimal`, so `33.333` is rejected, not rounded;
  - `mirek` is an integer from 153 to 500;
  - `transitionMs` is an integer from 0 to `MAX_TRANSITION_MS`;
  - `mode` is `active`, `static` or `dynamic`; they map to `recall.action` `active`, `static` and
    `dynamic_palette`. The default is `active`;
  - a `light` body without any of `on`, `brightness` or `mirek` is 400;
  - `on:false` together with brightness or mirek is 400;
  - unknown fields are ignored.

  `MAX_TRANSITION_MS` is provisionally 6,553,500. 3d measures the bridge's maximum, records it in PLAN §6.1 and
  sets it.
- **What each call sends:**
  - a `light` sets `on:true` when brightness or mirek is set (PLAN §6.1);
  - a recall sends `dimming` only when `brightness` is given, and `duration` only when `transitionMs` is given.
- **All-off** (PLAN §3.3, O13):
  1. when it starts, before the limiter, it calls `supersedeQueued(group, lighting, allOffId)` on every room and
     zone, one queue lock at a time;
  2. for each `Sweep` with a `runningBefore`, it calls `OutcomeStore.await` with the time left of **one shared
     10 s deadline**, and checks the result's phase. A command still running when the deadline passes is logged
     with its group, and the all-off goes on;
  3. one group-class PUT;
  4. on success, `clearSettling` on every room and zone, since all are swept.
- **Each 3b command is exactly one bridge call**, taking one group-class slot.
- **The executor** checks that the group is still in the current catalogue (and not gone) when the command runs.
  If not, the command fails `unknown-resource`.

### Configuration and the app key (PLAN §4)

- **`HueProperties`** (`@ConfigurationProperties("hue")`, validated) has:
  - `server-port`;
  - `bridge-ip`: an IP literal; a host name fails startup;
  - `bridge-id`: 16 hex characters, case ignored;
  - `tls.pin-sha256`: optional;
  - `pins`;
  - `app-key-file`: default `/run/secrets/hue.app-key`.

  A release may only add optional keys.
- **The app key** is not a Spring property. There is no `configtree`, and no `hue.app-key` property exists, so
  neither an environment variable nor any other property source can supply or override it.
  - `bridge.AppKeyFile` reads `app-key-file` once at startup (`config` only calls it).
  - It holds the key in an `AppKey` value whose `toString()` is `"[redacted]"`.
  - A missing, unreadable or empty file fails startup with a message pointing to SETUP.md.
  - Tests:
    - the key comes from a temp file;
    - (no environment-variable test: with no `hue.app-key` property there is nothing for one to override. The
      file's **path** can be set through `hue.app-key-file` like any property; only the key's value never comes
      from a property);
    - the redacted `toString`;
    - the startup log at DEBUG never contains the key;
    - actuator exposes only `health` (`/actuator/env` and `/actuator/configprops` are 404).
- **`application.yaml`** sets `server.port: ${hue.server-port}`, the non-optional `file:` import of
  `/config/config.yaml` (PLAN §4), and `springdoc.api-docs.enabled=false`.

### OpenAPI (moved from step 2)

- **springdoc 3.2.0.** In the parent pom, `springdoc.version` changes to **3.2.0** (3.2.1 needs Boot 4.2 and fails
  `requireUpperBoundDeps`), and the managed artifact changes from `-webmvc-ui` to
  **`springdoc-openapi-starter-webmvc-api`**.
  - In the starter it is `<optional>true</optional>`.
  - In hue-service it has **test** scope. So the runtime jar doesn't carry it, OWASP's compile-scope scan doesn't
    see it, and the running service exposes only `/v1` and health.
- **The starter's springdoc metadata** for `/v1/state`, `/v1/events`, `/v1/commands/{id}`, `/v1/commands` and the
  problem responses (STEP-2's moved item). It is an `OpenApiCustomizer` bean in the starter, active only with
  `@ConditionalOnClass` on springdoc.
- **`hue-service/openapi.json`** is committed. A **drift test** (tagged `spring`) generates the document and
  compares it with the committed file, with fields sorted. On a mismatch, the failure message gives the
  regeneration command:
  `./mvnw -pl hue-service -am test -Dtest=OpenApiDocumentTest -Dsurefire.failIfNoSpecifiedTests=false -Dhome.openapi.write=true`.
- **`openapi-diff`** is a **step in the existing `lint` job**, not a new job, so branch protection needs no change.
  - It compares the PR's `hue-service/openapi.json` with the one on `github.base_ref`, so stacked PRs work, and
    fails on a breaking change.
  - When the base has no such file (this PR), it passes and says so.
  - It follows the job's `DOCS_ONLY` pattern.
  - The tool image is pinned by version and digest.

### 3b tests

- **Keys:** key derivation (the table above), scene keys, collisions, and pins: a match, a missing id, a duplicate
  id, a duplicate key, an invalid key, an invalid id, and a pin beating a derived key.
- **Renames:** a rename emits `catalogue-changed`. A gone key reports `gone`, gets 404, and comes back on a rename
  back, all with no second `register`.
- **The catalogue** from the fixtures: room membership through devices, zone membership direct, scene groups and
  levels, and capabilities. `GET /v1/catalogue` causes no bridge traffic (`FakeBridge` counts requests).
- **Overlap:** the overlap map, and `clearSettling` on overlapping groups after a success.
- **The planner,** with `platform-core`'s test fixtures:
  - covering;
  - combining, both directions, including the `transitionMs` rule;
  - the toggle pair cancelling;
  - a recall covering `on` and `light`, but not the reverse;
  - the merge across an all-off, as pinned above.
- **`FamilyProjection`:** a partial `light` merging into `before`, and `settledBy` for each field.
- **Validation:** each 400 case above, including `33.333`, `"50"` and `on:false` with brightness.
- **The executor** against `FakeBridge`:
  - each command's exact PUT body;
  - `errors[]` with a 200 → `device-error` with the description;
  - 404 → `unknown-resource`;
  - 401 → a logged key error;
  - 429 then success;
  - 429 until 5 s → `rate-limited`;
  - one `RESET`, then success on retry;
  - a timeout → `device-timeout`, with the bridge still online;
  - two timeouts → offline, then 503 at enqueue.
- **All-off:**
  - commands queued on two zones before it are superseded;
  - a command queued after it runs after it;
  - a running command is awaited;
  - one still running at the shared 10 s deadline doesn't hold it longer;
  - `bridge/home` settles on `on:false`.
- **MockMvc** (tagged `spring`): every endpoint's 202, 400, 404 and 503, and `Prefer: wait`.
- **The whole application** starts against `FakeBridge` with an app-key file in a temp directory.
- **ArchUnit:** the rules above.

## 3c: snapshot and restore

As PLAN §6.6, with these build details and two corrections.

- **Snapshot** is a spec with no family and `dependsOn = {lighting}`.
  - It makes one `GET /clip/v2/resource/light`, a group-class call.
  - It keeps `Snapshot(Instant at, Map<lightId, LightSnapshot>)` for the lights in the group at that moment.
    `LightSnapshot` holds:
    - `on`;
    - `brightness`, if the light is dimmable;
    - its colour: `Mirek(int)` when `mirek_valid` is true, else `Xy(x, y)` if it has colour, else none;
    - `gradient.points` and `gradient.mode`, if present;
    - `effects.status`, if present. A GET returns `status`, not `effect`.
  - **A snapshot is whole or it is not kept.** If the read lacks a light of the group, or a light of the group
    doesn't parse, or doesn't say whether it is on (a missing `on` is not "off"), the command fails
    `device-error` with `failedStep: light/<key>` (the first such light by key, or `light/<hashed id>` if it has
    none) and the group keeps its **earlier** snapshot, so a restore never "succeeds" over a partial one. If a
    light of the group is **absent** from the read (not merely malformed or lacking `on`), the cache holds a light
    the bridge no longer has, so the command also starts a topology reconciliation (the path a 404 takes) to heal a
    lost delete event.
  - The snapshots are a `ConcurrentHashMap` keyed by the group's **Hue id**, not its key, so a rename keeps the
    snapshot. A snapshot is replaced wholesale, kept after a restore, and lost on restart.
  - The group's reported state carries `snapshotAt` (ISO-8601, or null); it is documented in PLAN §6.1 and, in step 6, `docs/API.md`, because `reported` is untyped in `openapi.json`.
- **Restore body:** exactly one of `{transitionMs}` or `{positionMs, durationMs}`.
  - Both, or neither, is 400. So is a negative value, or `positionMs > durationMs`.
  - A length over `MAX_TRANSITION_MS` is accepted and capped per light (§6.6).
  - The spec carries the length. The executor computes the end of the fade as **the command's `enqueuedTick` plus
    the length**, a `Deadline` on the ticker, and each light's transition is the time left to it, read when that
    light's call is sent (so a step of the wall clock cannot move it). A restore never merges, so its enqueue tick is
    its own.
- **Restore spec:**
  - family `lighting`;
  - `covers` is false for everything, and `off`, `all-off` and `recall` cover it;
  - it never combines.
  - **Correction to PLAN §6.6:** `desired(before)` returns `before` unchanged. `CommandSpec` hooks must be pure,
    and a value read from the mutable snapshot map would go stale when a snapshot is replaced. So a restore shows
    no desired lighting value. PLAN §6.6 and AGENTS.md are updated.
- **Run:**
  - With no snapshot, fail with `Failed(conflict, reason: no-snapshot)`.
  - Otherwise take the lights in the snapshot that are still in the group's current light set, in a stable order:
    lights without dimming first (they switch at the start), then by light key.
  - For each, acquire a **light-class** slot, compute `durationMs = clamp(endAt − now, 0, MAX_TRANSITION_MS)`, and
    send `PUT light/{id}`:
    - **was off:** `{on:{on:false}, dynamics:{duration}}`;
    - **was on:** `{on:{on:true}, dimming?, exactly one of color_temperature:{mirek} | gradient:{points, mode} | color:{xy} (in that order of preference), effects:{effect}?, dynamics:{duration}}`.
      `effects.effect` is the captured `status`, or `no_effect` if the light has effects and the snapshot had none
      or `no_effect`;
    - **no dimming:** `{on}` only.
  - A light that has left the group is skipped and logged at DEBUG.
- **Failures:**
  - A light's 429 is retried until 5 s after **that light's** first attempt.
  - A light that still fails is recorded, and the rest are still sent.
  - The outcome is then the **first** failure, with `failedStep: light/<key>`, and settling is cleared on the
    group.
  - Success clears settling on overlapping groups.
- **3c tests:**
  - every case in PLAN §6.6's "Tests" paragraph, each as its own test, against `FakeBridge` on manual time;
  - another group's command, sent during a restore, goes out within about 1 s rather than after every light;
  - a snapshot survives a rename of its group;
  - `effects.status` is captured and written back as `effects.effect`;
  - read-only gradient fields are never sent.

## 3d: operations and the first deploy

- **The image publish job** (PLAN §9):
  - on a push to `main` or a `v*` tag, with `packages: write` for that job only;
  - `build-push-action` with `provenance: mode=max` and `sbom: true`;
  - `actions/attest-build-provenance` with `push-to-registry: true`;
  - GHCR package public.
- **compose:** the `hue-service` entry, with the image by digest from the compose override that `deploy.sh`
  writes, the `hue.app-key` secret mounted at `/run/secrets/hue.app-key`, the shared config bind, and the
  healthcheck.
- **`scripts/deploy.sh vX.Y.Z`** does **exactly what PLAN §9 specifies**, and is ShellCheck-clean:
  - it looks up the tag's digests;
  - for each, it runs `gh attestation verify oci://ghcr.io/gregochr/home-control-<module>@sha256:… --repo gregochr/home-control --signer-workflow gregochr/home-control/.github/workflows/<publish workflow>.yml`;
  - it writes the digests into the compose override, never `.env`;
  - it keeps release state in `/opt/home-control/release.json`;
  - it records RestartCounts, polls for up to 180 s, and rolls back from `release.json`;
  - it holds a lock file;
  - it runs no `sudo` and states what needs root.
  - `gh` on the box authenticates with a fine-grained token that has **no permissions**, which is enough to read a
    public repo's attestations. The token lives in `/opt/home-control/secrets/gh-token` (0400, the owner), and
    the script reads it into `GH_TOKEN` for the `gh` call only.
- **`docs/SETUP.md`** already exists; 3d extends it with:
  - enabling ufw: SSH and the box's existing services first, then default deny, then 8782 from the LAN and
    `tailscale0`;
  - binding Companion to `127.0.0.1` (O11);
  - moving the spike's app key to `/opt/home-control/secrets/hue.app-key` (0400, uid 10001), then shredding the
    spike copy and the spike folder;
  - creating the `gh` token;
  - writing `config.yaml` from `config.example.yaml`;
  - reading ids from `GET /v1/catalogue` to pin keys;
  - the `openssl s_client` diagnosis command, and how to read the SPKI hash for a pin from the service's log;
  - the first deploy.
- **The first deploy**, with the owner, after ufw is on:
  - the owner does everything that needs `sudo`;
  - Claude runs read-only checks over Tailscale SSH: health, `GET /v1/state`, `GET /v1/catalogue`, and a scan of
    the logs for the key;
  - the running service's own handshake confirms the Java PKIX path against the real leaf.
- **Hardware checks** (PLAN §10 step 3). They run in one session the owner schedules: lights in a room will change,
  so not during a film. Each result goes into PLAN §6 in public-safe terms (counts, timings, behaviour; no names or
  ids):
  1. the bridge's maximum `dynamics.duration`, which then sets `MAX_TRANSITION_MS`;
  2. whether decimal brightness is accepted, and how it is rounded on read-back;
  3. whether `grouped_light` accepts `color_temperature.mirek` on this firmware;
  4. lights shared by an overlapping room and zone, and what each group's state shows;
  5. a toggle pair on a partly lit room: expect no change (O16);
  6. all-off with a transition;
  7. whether `GET /resource/light` mid-transition returns the current or the target value;
  8. a restore over several minutes on a room;
  9. whether a per-light PUT during a dynamic scene or an effect stops them;
  10. the level a light comes back at when switched on after an off with a transition.

  A result that contradicts the plan becomes a PLAN change in a follow-up PR, not a silent code change.

## Gates and delivery

- Every gate as it stands:
  - Checkstyle with its metrics limits;
  - SpotBugs with FindSecBugs;
  - ArchUnit;
  - JaCoCo per class: 95% lines, 90% branches;
  - PIT on `bridge`, `catalogue` and `command`, at the parent's threshold;
  - OWASP, CodeQL and the linters.

  No threshold, exclusion or suppression changes without asking the owner. None is planned: the Spring packages
  fall under the existing `*.api.*` and `*.config.*` exclusions.
- Each PR is built by Sonnet in a worktree, from this file and the PLAN sections it names, with a `changelog.d/`
  entry. Before the PR opens, Opus reviews the diff read-only and greps it for Mockito `any(`/`anyX(` and
  `lenient(`. Then CI, Codex 👍 on the exact head commit, and a squash-merge.

## Changes in this PR, outside STEP-3.md

- **PLAN §4:** the `rooms`, `zones` and `scenes` name maps are replaced by `pins` (key → hashed `id`), and
  `app-key-file` is added. The app key is read from that file, not through `configtree`.
- **PLAN §6.1:** scenes are catalogue entries, not resources with state; `bridge/home` reports `on`; `unresolved`
  lists ids and pin keys; `gone` is added.
- **PLAN §6.2:** a 429 is retried until 5 s after the call's first attempt; the online rules.
- **PLAN §6.5:** only the legacy root ships, with its fingerprint and the 2026-12-06 verification; the newer root's
  fingerprint for reference, and why it doesn't ship; pins are of the SPKI.
- **PLAN §6.6:** restore's `desired` is `before`; snapshots are keyed by Hue id; effects are captured from `status`.
- **PLAN §3.1, §6.3, §6.4:** scenes aren't resources; pins use the hashed id; key derivation and collisions.
- **PLAN §7:** the deck's `hue_scene_<scene>_active` comes from the scene's group's `activeScene`, through the
  catalogue.
- **PLAN §10 step 3:** split into 3a.1 to 3d.
- **PLAN §11 Q2:** updated for the roots.
- **`config.example.yaml`:** the `hue` section with `pins` and `app-key-file`.
- **AGENTS.md deliberate decisions:**
  - pins by hashed id;
  - resources are never unregistered (`gone`);
  - lights are catalogue entries only in v1;
  - scenes have no state;
  - restore's `desired` is `before`;
  - the merge across an all-off;
  - only the legacy root ships.

## Review log

### v2 → v2.1 (refuter, 2026-12-06)

- **Blocker fixed:** online could stay false after a command-caused hard failure. Now any hard failure forces a
  reconnect, and only a catch-up sets online.
- **Should-fix:**
  - only full-length call timeouts count as failures;
  - an offline bridge, or a missing catalogue, gives 503 before any 404;
  - `bridge/home` is registered at startup;
  - new keys are registered before the catalogue is published;
  - the deck maps scenes through the catalogue (PLAN §7);
  - the PLAN §4 block is fully rewritten, along with the other PLAN leftovers;
  - `light`, `on`, `off` and `toggle` drop `activeScene`, and a null `before` is defined;
  - rules are moved out of the PIT-excluded `api` and `config` packages;
  - 3a.1's gaps are filled: the backoff waits through `Waiter`, HTTP deadlines run on real time, an exception
    mapping table, the public surface, and what the fixtures' structure handover contains.
- **Nits:** the app-key wording, and all-off clears settling on every room and zone.
- **Codex (PR #22):** a later `on:false` is never lost in a merge. A `light {"on":false}` is enqueued as `off`, which
  never combines and covers the earlier commands, so neither an earlier `on` nor an earlier brightness survives it.

### v1 → v2 (three lenses, 2026-12-06)

- **Platform fit:**
  - **Blockers fixed:**
    - the platform can't unregister, so gone resources stay registered as `gone`;
    - the hue controllers are named;
    - scenes have no state.
  - **Should-fix:**
    - `AvailabilityCheck` is wired;
    - the `FamilyProjection` value and `settledBy` are defined;
    - `bridge/home` reports `on`, so all-off settles;
    - restore's `desired` is pure;
    - combining's direction and `transitionMs` are defined, and the merge across an all-off is pinned;
    - the springdoc pin is fixed;
    - `platform-common` is dropped.
  - **Nits:** the liveness supplier, `endAt` from `enqueuedAt`, the shared all-off deadline and its phase check,
    scalar coercion, the grouped_light mirek check, and the PLAN edits list.
- **Hue, TLS and security:**
  - **Blocker:** the newer root ships nothing useful without its intermediate, so only the legacy root ships, now
    fetched and verified against the real leaf.
  - **Should-fix:**
    - the app key is read from a file, not through `configtree`;
    - event deltas are deep-merged;
    - effects are read from `status`, and gradient `mode` is restored;
    - a stale pooled connection is retried once, and a single timeout doesn't take the bridge offline;
    - the deadline cancels the original future, with a capped body subscriber;
    - BouncyCastle stand-ins copy the real certificates' extensions;
    - the attestation check names `--repo` and `--signer-workflow`;
    - the fixture scan covers EUI-64, the bridge ID and an allow-list of types.
  - **Nits:** SPKI pins; any `errors[]` is a failure; 401 is handled; `dynamic_palette` via `mode: dynamic`; the
    `bridge_id` cross-check; the leaf subject never leaves the logs.
- **Gates and testability:**
  - **Blockers fixed:**
    - the image workflow is split between 3b (build) and 3d (publish and attest);
    - `deploy.sh` follows PLAN §9;
    - the app-key test is now achievable;
    - the springdoc pom change is named;
    - PIT needs no change, because the Spring packages are `api` and `config`.
  - **Should-fix:**
    - the `Waiter` seam and parked-thread tests;
    - every duration is injected, and no `Thread.sleep`;
    - the 3a/3b boundary goes through `BridgeStatusListener`;
    - 3a is split in two;
    - 3a is a plain jar;
    - `openapi-diff` is a step against `base_ref`;
    - the exact regeneration command.
  - **Nits:** no jqwik; the BouncyCastle version property and PKIX date from `Clock`; five-thread FIFO; SETUP.md is
    extended, not written.
