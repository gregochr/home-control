# Step 4: sonos-service

Status: **plan v2** (2026-12-07), revised after three adversarial reviews (locks and concurrency; the Sonos protocol;
build, security and testability) and a refuter; the review log is at the end. It turns `docs/PLAN.md` §5
(sonos-service), §3.3 (queues and locks), §4 (configuration), §8 (testing), §9 (operations) and step 4 of §10 into PRs
Sonnet can build. Where this file and PLAN disagree, PLAN is updated in the same PR as this file ("Changes in this PR,
outside STEP-4.md").
`docs/SPIKE-1C.md` C1–C6 are facts measured on the real speakers; nothing here contradicts them.

## Scope and split

Step 4 builds the second device service. It lands as **six PRs plus a follow-up**, in order; each depends on the
one before.

| PR | Contents |
|---|---|
| **4.0** | **Platform extraction**, a pure refactor: the HTTP deadline exchange, the capped body subscriber, the `Waiter` seam, key derivation, hashed ids and pin checks move from hue-service into `platform-core`, and `TestPatience` into its test fixtures. hue-service behaves exactly as before |
| **4a** | `sonos-service` as a plain jar, the **`device` seam** (`SonosTransport`, neutral records, `CallResult`) and the first half of the **UPnP client** (Spring-free): SOAP with overall deadlines, secure XML, the parsers (ZoneGroupState, LastChange, DIDL, Browse, faults, device description, property sets), the DIDL and envelope writers, fault mapping, the single calls, and scrubbed fixtures with their scanner |
| **4b** | The second half of the client, `upnp.link`: SSDP discovery and the local address, seeds and household choice, the topology cache, player health, GENA subscriptions, the NOTIFY listener, SEQ tracking, coalesced full reads, the probe and reconciliation, and the `SonosTransport` implementation |
| **4c** | The **service**: Spring Boot packaging, keys and pins, the catalogue and favourites cache, room and `household/home` state, the lock layer, and the commands that need only the topology **read** lock: transport, `playpause`, next and previous, volume (set, up, down), `group-volume`. Controllers, `GET /v1/catalogue`, `GET /v1/rooms/{room}`, config, OpenAPI, the image build |
| **4d** | **Topology and play**: group, ungroup and `group/toggle`, favourites (routing by scheme and through the queue) and streams (URL rules, DIDL), and the 5.4a sequence with `members` and `volume`: every user of the topology **write** lock |
| **4e** | **Operations and the hardware session** (needs the owner, not before Thursday 2026-12-10 evening): publish job, compose, `docs/SETUP.md`, deploy, `real-device` tests, the hardware checks including AirPlay |
| **4f** | **Hardware follow-ups**, sized by what 4e finds: no-`res` favourites, the https stream form, fault codes. Possibly empty |

**Why this split.**
- **4.0 first, alone.** Sonar's quality gate fails new code with more than 3% duplication, and Sonos needs the same
  deadline-bounded HTTP exchange, key derivation and id hashing that hue-service has. Moving them is a refactor of
  merged, gated code: reviewing it apart from new Sonos code keeps both reviews honest, and hue's unchanged tests
  prove nothing moved.
- **4a and 4b split the client where hue split it**: 4a is request/response and parsing with no background
  threads; 4b is everything that runs on its own (discovery, renewals, the listener, the probe). 4b is where the
  concurrency and the network-test risk live, so it gets its own review and its own PIT shard.
- **4c and 4d split the service by the topology lock.** 4c brings the lock layer and every read-lock command;
  4d brings every write-lock command and the multi-call play sequences. The lock layer and its discipline checks
  are reviewed in 4c on simple commands before 4d's sequences depend on them. A single service PR would be about
  the size of 3b plus 3c together, which was too heavy to review.
- **4e needs the owner and real speakers**; nothing earlier does. Code changes that the hardware forces go in 4f,
  so 4e stays an operations PR and no finding is fixed silently.

## Module layout

`sonos-service`, `<finalName>app</finalName>`, added to the parent's `<modules>`. In 4a and 4b it is a plain jar,
with no `spring-boot-maven-plugin`; 4c adds the plugin, `SonosServiceApplication` and the image-matrix entry.
Packages under `org.gregochr.home.sonos`:

| Package | PR | Contents | May depend on | PIT shard |
|---|---|---|---|---|
| `device` | 4a | The seam: `SonosTransport`, `DeviceListener`, `CallResult`, `Refusal`, the neutral records (`PlayerId`, `Player`, `Topology`, `Group`, `TransportState`, `PlayerReport`, `Favourite`, `StreamTarget`) | JDK, `platform-core` | `sonos-service-relay` |
| `upnp` | 4a, 4d | SOAP, secure XML, parsers and writers, fault mapping, the calls; 4d adds favourite routing and the play sequences | `device`, JDK (incl. `javax.xml`), slf4j, `platform-core` | `sonos-service-upnp` |
| `upnp.link` | 4b | SSDP, address choice, topology cache, player health, subscriptions, the NOTIFY listener, SEQ, coalesced reads, probe, reconciliation, the `SonosTransport` implementation | `upnp`, `device`, the same libraries | `sonos-service-link` |
| `room` | 4c | Keys, pins, the catalogue, the favourites cache, room and household state, the `FamilyProjection`, availability | `device`, `platform-core` | `sonos-service-rest` |
| `command` | 4c, 4d | Specs, validation, the enqueue path, the lock layer, the executor and its runners | `device`, `room`, `platform-core` | `sonos-service-command` |
| `api` | 4c | Controllers | everything, and Spring | excluded by `*.api.*` |
| `config` | 4c | `SonosProperties`, wiring, lifecycle | everything, and Spring | excluded by `*.config.*` |

- **The seam is enforced.** `room` and `command` depend on `device`, never on `upnp` or `upnp.link`. Only `config`
  wires the implementation in. This is PLAN §5.9's port-1443 escape hatch made real, and it gives the command tests
  a plain in-memory `FakeSonos` (an implementation of `SonosTransport`) instead of Mockito.
- **`api` and `config` stay thin**, exactly as STEP-3: every rule lives in a PIT-mutated class.
  - Body and members validation: `command.Validation`.
  - Stream URL rules: `command.StreamUrls`.
  - Property rules (IP literals, caps, steps, pin and household formats): `room.SonosSettings` and the shared
    pin checks from 4.0.
  - The enqueue order of checks: `command.SonosCommands`.
  - The one-room lookup behind `GET /v1/rooms/{room}`: `room.RoomLookup`.

  Opus's diff review checks that no branch with a rule sits in `api` or `config`.
- **ArchUnit** (`SonosArchitectureTest`, added in 4a with `allowEmptyShould(true)` so later packages are bound when
  they appear):
  - nothing outside `api` and `config` imports Spring or `org.gregochr.home.platform.web`;
  - `device` depends only on `device`, `java..` and `org.gregochr.home.platform.core..`;
  - `upnp` (not `upnp.link`) depends only on `upnp`, `device`, `java..`, `javax..`, `org.slf4j..` and
    `org.gregochr.home.platform.core..`; no Jackson, since everything is XML;
  - `upnp.link` depends on the same, plus `upnp.link` itself and **`com.sun.net.httpserver..`** (the NOTIFY
    listener is a JDK `HttpServer`);
  - `room` and `command` don't depend on `upnp..`; `upnp..` and `room` don't depend on `command` (which is what
    keeps device locks out of link and state code, "The lock layer");
  - no service depends on another (`..hue..`, `..deck..`);
  - the shared rules: no standard streams, generic exceptions, java.util.logging or field injection.

  `SonosTestRulesArchitectureTest` applies the shared `TestRules.all()` (ADR-0026, H6e.1).
- **No Jackson in the client.** The client speaks XML only; Jackson appears in `api` and the state records'
  serialisation through the starter.

## Testing rules for every PR

As STEP-3, plus the lessons of step 3:

- **No real waiting.** Every duration is a constructor parameter: call deadlines, body caps, renewal fraction,
  backoff bounds, probe, reconciliation and favourites periods, the initial-NOTIFY wait, lane bounds, lock-wait
  limits. Tests use small values on `ManualClock` and `ManualScheduler`.
- **No `Thread.sleep` in any test.** Cross-thread steps use `FakeSpeaker`'s and `FakeSonos`'s latches ("request N
  received", "hold this response until released", "NOTIFY delivered") and the `Waiter` seam from 4.0, so a test can
  wait until N callers are parked before it advances the clock.
- **Lock waits are real time.** `ReentrantLock.tryLock(timeout)` parks on the real clock and `ManualClock` can't
  wake it, so lock tests don't use `Waiter`. `HouseholdLocks` exposes `hasQueuedThread` and `getQueueLength` for T,
  C and V, and tests wait (with `TestPatience`) until the expected thread is queued before they release a latch. A
  "timed out while parked" case uses a small **real** limit (1–50 ms) against a lock held by a latch; a "deadline
  already passed" case needs no waiting at all.
- **Coverage never depends on thread interleaving.** JaCoCo's per-class gate failed twice on CI in step 3 because a
  branch was only reached when one thread lost a race. So every branch has a deterministic test: a held response, a
  latch, or a deadline already in the past. In particular:
  - a lock-wait timeout is tested with the deadline already passed, or with a small real limit against a
    latch-held lock (above);
  - the coalescer's "pending" branch is tested by holding the first read's response at the fake, not by racing;
  - the SUBSCRIBE/initial-NOTIFY race is tested by holding the SUBSCRIBE response while the fake sends the NOTIFY.
  Stress tests (seeded random mixes) assert invariants only (no rule violation, and a final outcome for every
  command, whatever it is); no branch may rely on them for coverage.
- **Real network in tests.** Every test server binds `127.0.0.1:0`. The test rig's **connect timeout is generous**
  (`TestPatience.SOCKET`, a fixed 20 s since H6e.2), never production's 2 s: a cold socket under a loaded runner outlasted 2 s in step
  3. Only tests *about* a deadline use a short real deadline (about 200 ms) against a stalling fake, and they assert
  the result, never a measured duration.
- **PIT patience.** `TestPatience.PATIENCE` (from `home.test.patience`, 3 s under the `pit` profile) for pure thread
  hand-offs; `TestPatience.NETWORK` (`max(PATIENCE, 8 s)`, so 8 s under PIT) for anything that waits on a socket;
  `TestPatience.SOCKET` (fixed, 20 s) for a timeout handed to the code under test and a fake server's holds
  (H6e.2; PLAN §8). 4.0 moves the class into
  `platform-core`'s test fixtures. sonos-service's pom overrides the `pit` profile as hue's does: `targetTests`
  `org.gregochr.home.sonos.*` and `-Dhome.test.patience=3`.
- **`api` and `config` still need 95% lines and 90% branches.** JaCoCo excludes only `*Application`; PIT's
  exclusion of those packages doesn't excuse them from coverage, which comes from the tests tagged `spring`.
- **Sonar, from the first commit.** Every `catch (InterruptedException e)` restores the flag
  (`Thread.currentThread().interrupt()`) or rethrows (S2142). Regex alternations are grouped explicitly,
  `(?:^a)|(?:b$)` (S5850). No `printStackTrace`, no generic `catch (Exception)` that swallows.
- **Mockito: no `any()`/`anyX()` matchers and no `lenient()`.** Exact arguments and `verifyNoMoreInteractions`.
  The device side is faked with `FakeSonos` and `FakeSpeaker`, not mocks. Opus greps every diff for `any(`,
  `anyString(`, `anyInt(` and `lenient(` before Codex is asked; every Codex round should find none.
- **Seeded random, no jqwik.**
- **Stability loops** (CLAUDE.md, owner 2026-12-06), for every new threaded or HTTP test class (4b's link tests, the
  listener tests, 4c's and 4d's lock tests): repeat in one JVM with a throwaway `@RepeatedTest` or suite wrapper
  (never committed), `-Dtest=` for only the changed classes, `-o -q -Djacoco.skip -Dcheckstyle.skip
  -Dspotbugs.skip`, the load check as 4 loops in parallel with separate build dirs, stop at the first failure, keep
  the default patience; 50 repetitions per loop unless the brief says otherwise. Then one full gated `verify`.

## 4.0: platform extraction

A refactor with no behaviour change. Its proof is that hue-service's tests pass with only import changes, and the
hue ids in its fixtures are byte-for-byte the same.

- **`org.gregochr.home.platform.core.http`** (new):
  - `CappedBodySubscriber`, moved as is;
  - `DeadlineExchange`: `sendAsync`, then `get(remaining)` on the **original** future, `cancel(true)` on that
    future at the deadline, a capped body. It makes **one attempt** and returns a sealed `Exchange`:
    `Answered(status, headers, body)`, `TooLarge(int status, long limit)`,
    `Failed(FailureKind kind, Throwable cause, boolean responseStarted)`, `TimedOut()`. The
    cause and `responseStarted` are kept because hue needs them: TLS is classified from the cause, and a reset after
    the response began must not be retried;
  - `FailureKind`: `CONNECT_REFUSED`, `NO_ROUTE`, `RESET`, `OTHER`, from the cause chain as hue's `FailureMapper`
    does today. **TLS classification stays in hue**: it inspects `Failed.cause()` for an `SSLException` first, then
    uses the kind, so `platform-core`'s ArchUnit allow-list gains nothing (`javax.net.ssl` stays out).
  - **Retry loops stay with each caller**: hue's one-retry-on-reset (and its 429 backoff) stay in hue's
    `BridgeTransport`; Sonos has its own (4a). `DeadlineExchange` never retries.
  - hue's `BridgeTransport` and `FailureMapper` become thin adapters over these, keeping `BridgeResult`.
- **`…platform.core.time`**: `Waiter` and `ClockWaiter`, moved. **The test waiters hue uses (`ParkingWaiter`,
  `AdvancingWaiter`, `BlockingWaiter`) move to `…platform.core.testing`** (decided: sonos-service's link and 4d's
  verify wait use them).
- **`…platform.core.naming`** (new):
  - `KeyDerivation`, moved (NFKD, strip marks, lowercase, runs of other characters to `_`, trim `_`; none if
    empty, starting with a digit or over 32 characters);
  - `DeviceIds.of(String prefix, String raw)`: the first 16 hex characters of SHA-256 over `prefix + raw`, and
    `isValid`. `HueIds.of(id)` becomes `DeviceIds.of("hue:", id)`. A test pins a fixed vector, so hue ids can't
    change;
  - `PinChecks.check(kind, entries)`: the generic half of hue's `PinRules` (duplicate id, duplicate key, invalid
    key, invalid id), each failing startup with the same messages as today.
- **Test fixtures**: `TestPatience` becomes public in `…platform.core.testing`, with the same property and values.
  `LogCapture` moves too if both services use it.
- **PIT**: the moved classes are mutated in the `platform-core` shard now. The `hue-service-bridge` shard shrinks.
- **Tests** move with their classes. New: the `DeviceIds` vector test; `DeadlineExchange` tests for each `Exchange`
  case against a JDK `HttpServer` fake (answered, too large, refused, reset, stalled body at the deadline, the next
  call opening a new connection).

## 4a: the device seam and the UPnP client, part 1

### Decided in the build (4a)

- `favourites(PlayerId from, Instant)` takes the player to ask until 4b's anchor (the household's current anchor
  speaker) exists.
- The SSDP reply fixtures and the 401/403 fixtures move to 4b, with the SSDP parser.
- `Player.model` lands in 4c.
- `PlayerReport` tells "track cleared" from "track not carried" with a `TrackState` (absent, cleared, present), and
  its two metadata fields each hold one document on both paths: `avTransportMetadata` (an event's
  `AVTransportURIMetaData`, a read's `CurrentURIMetaData`) and `enqueuedMetadata` (events only; null on a full read).

### The seam (`device`)

`SonosTransport` is everything the service needs from the speakers. **It grows PR by PR**: each method, and each
record, lands in the PR that first uses it, so no stub or unused type ever sits below the per-class coverage gate.
The listing below is the end state; the comments say which PR adds what (4a: the records and calls its parsers and
single calls need; 4b: status, listener, refresh and the implementing class; 4c: nothing new; 4d: grouping and
plays). Every call takes a `Deadline` (the platform's monotonic `time.Deadline`, see "Monotonic deadlines" below) and
returns a `CallResult<T>`; none throws for a device failure. The listing keeps `Instant` where it was first drawn.

```java
public interface SonosTransport {
    Optional<Topology> topology();                                   // the last published, never blocks
    CallResult<Topology> readTopology(PlayerId from, Instant deadline);  // a direct GetZoneGroupState; publishes it
    CallResult<TransportState> transportInfo(PlayerId p, Instant deadline);
    CallResult<Void> play(PlayerId coordinator, Instant deadline);   // also pause, next, previous
    CallResult<Integer> volume(PlayerId p, Instant deadline);
    CallResult<Void> setVolume(PlayerId p, int volume, Instant deadline);
    CallResult<Void> join(PlayerId p, PlayerId coordinator, Instant deadline);        // 4d
    CallResult<Void> leave(PlayerId p, Instant deadline);                             // 4d
    CallResult<List<Favourite>> favourites(Instant deadline);                         // Browse FV:2, paged
    CallResult<Void> playFavourite(PlayerId coordinator, String favouriteId, Instant deadline);  // 4d
    CallResult<Void> playStream(PlayerId coordinator, StreamTarget stream, Instant deadline);    // 4d
    void refresh(PlayerId p, Service service);                       // ask for a coalesced full read (4b)
    PlayerStatus status(PlayerId p);                                 // online, apiDisabled; volatile, never blocks
    HouseholdStatus household();                                     // discovery, playersFound, eventsSilent, ...
    void addListener(DeviceListener listener);
}
```

- **`CallResult<T>`** is sealed. Every non-`Ok` case names the `Step` it failed at (`play`, `set-uri`,
  `add-to-queue`, `seek`, `browse`, `set-volume`, `join`, `leave`, `read-topology`, …):
  - `Ok(T value)`;
  - `Refused(Refusal refusal, int code, Step step)`: the speaker answered with a UPnP fault;
  - `Unreachable(Reason reason, Step step)`: `CONNECT_REFUSED`, `NO_ROUTE` or `RESET`;
  - `TimedOut(Step step)`: which deadline ran out makes no difference to the speaker's health (ADR-0043);
  - `ApiDisabled(Step step)`: HTTP 401 or 403;
  - `BadAnswer(Step step)`: another status without a fault, a body over the cap, unparseable or rejected XML.
- **`Refusal`** is the neutral meaning of a fault, so the command layer never sees UPnP codes:
  `NOT_AVAILABLE_NOW` (701, 711, 712, 715), `UNPLAYABLE` (714, 716, 737–739), `NOT_COORDINATOR_OR_UNPLAYABLE`
  (800, resolved by the command layer, below), `FIXED_VOLUME` (whatever the speaker returns for `SetVolume` on
  fixed output: none is known, so a fault is indistinguishable from any other and the row is pre-check only,
  from the room's reported `fixedVolume`, for set, up and down), `INVALID_ARGS` (402), `OTHER` (anything else,
  with the code).
- **`PlayerId`** wraps the RINCON UUID. It never leaves the service: `toString()` is `"PlayerId[redacted]"`, and
  the `room` package turns it into a hashed id for output.
- **`Topology`** is immutable: the household's visible players (`Player`: id, room name, address, `bootSeq`,
  model if known), groups (coordinator to members), invisible, satellite and bridge players (kept only so they are
  never mistaken for rooms), vanished devices with their reason, and `long readSeq` (4b).
- **`Player.address`** is the host **and port** from its `Location` (an `InetSocketAddress`), so tests can run
  several fake speakers on loopback. Which addresses are acceptable is an injected **`SpeakerEndpointPolicy`**:
  production accepts an IPv4 literal on port 1400 only (and rejects the ranges in 4b's address check); tests pass a
  policy listing their fake ports. It is a constructor parameter, never a config key, so no property can widen it.
- **No record leaks in `toString()`.** `Favourite`, `StreamTarget`, `PlayerReport` and `Player` override
  `toString()` to omit URIs, `r:resMD` and addresses (records print every component by default, and a log line or
  an assertion message on public CI would show them). A test builds each record from fixtures and asserts its
  `toString()` contains no fixture URI, `SA_RINCON` token or address. No parse exception's message goes into a log
  line or a problem's `detail` either (it can quote the document).
- **`DeviceListener`** receives `topologyChanged(Topology)`, `playerReport(PlayerId, PlayerReport)` (a merged
  partial: transport, track, URIs, volume, mute, fixed output), `favouritesChanged()`, `statusChanged(PlayerId)`
  and `householdChanged()`. It must not block; 4c's implementation hands off to the state assembler.

### SOAP (`upnp`)

- **Requests**: `POST http://<ip>:<port><controlPath>` with `Content-Type: text/xml; charset="utf-8"` and
  `SOAPACTION: "urn:schemas-upnp-org:service:<Service>:1#<Action>"`, through 4.0's `DeadlineExchange` on one JDK
  `HttpClient` (HTTP/1.1, connect timeout 2 s in production, a constructor parameter). Control paths:
  `/MediaRenderer/AVTransport/Control`, `/MediaRenderer/RenderingControl/Control`,
  `/ZoneGroupTopology/Control`, `/MediaServer/ContentDirectory/Control`, `/DeviceProperties/Control`.
- **The envelope** is written by `SoapEnvelopeWriter` with `XMLStreamWriter`: arguments in the action's declared
  order, every value escaped exactly once by the writer. No string concatenation of XML anywhere.
- **The overall deadline** covers the body (PLAN §3.3): the earlier of the call's own 5 s and the command's
  deadline. A response body is capped at **2 MiB** (`BadAnswer` beyond).
- **A stale pooled connection** (`RESET` before any response bytes, `Failed.responseStarted` false) is retried
  once, at once, on a new connection, **only for calls that are idempotent**, because repeating them leaves the same
  state: the reads (`Get…`, `Browse`), `SetAVTransportURI` (including the `x-rincon:` join: setting the same URI
  twice is the same group), `Seek` (to an absolute track number), `Play`, `Pause`, `SetVolume` (absolute) and
  `BecomeCoordinatorOfStandaloneGroup` (a room already alone stays alone). **Never retried**: `Next`, `Previous` and
  `AddURIToQueue`, which would act twice. For those a first reset fails the call as `BadAnswer(step)` with reason
  `connection-reset` and doesn't count as a hard failure, because the speaker may have acted. The retry loop lives
  in the Sonos client; 4.0's `DeadlineExchange` makes one attempt. The call's limit is one `Deadline` (the earlier of
  `now + 5 s` and the command's deadline), and the retry is sent with that same deadline, so it gets only the time that is left of it, never a fresh 5 s.
- **Fault parsing**: an HTTP 500 whose body is a SOAP `Fault` with `UPnPError/errorCode` becomes `Refused` through
  `UpnpFaults`:

  | errorCode | `Refusal` |
  |---|---|
  | 701 Transition n/a, 711 Illegal seek target, 712 Play mode n/a, 715 Content busy | `NOT_AVAILABLE_NOW` |
  | 714 Illegal MIME-type, 716 Resource not found, 737–739 (content or service unavailable) | `UNPLAYABLE` |
  | 800 (Sonos: not the coordinator, or the content can't be played) | `NOT_COORDINATOR_OR_UNPLAYABLE` |
  | 402 Invalid args | `INVALID_ARGS` |
  | anything else (401, 501, 7xx, 8xx, unknown) | `OTHER`, with the code |

  An HTTP 401 or 403 is `ApiDisabled`; a 404 or another status without a parsable fault is `BadAnswer`.
- **Logging**: never a SOAP body, a URI or metadata (they can carry music-service tokens, PLAN §5.8). A call logs
  its action, the player's hashed id and the result kind. Query strings in anything logged are redacted. A
  log-capture test asserts no fixture URI or `r:resMD` fragment appears at DEBUG or TRACE.

### Secure XML

- **`SecureXml`** is the only factory for parsers. It uses StAX, **`XMLInputFactory.newDefaultFactory()`** (never
  `newInstance()`, which a classpath jar could redirect; a test asserts the implementation class is the JDK's),
  with `SUPPORT_DTD = false`, `IS_SUPPORTING_EXTERNAL_ENTITIES = false`, `IS_REPLACING_ENTITY_REFERENCES = false`,
  `IS_COALESCING = true` (or text read with `getElementText`, so split character events can't truncate a value),
  `ACCESS_EXTERNAL_DTD = ""`, `ACCESS_EXTERNAL_SCHEMA = ""` and secure processing; and **any `DTD` event rejects the
  document**, whether or not it declares entities. The factory is configured and `createXMLStreamReader` called **in
  the same method**, because FindSecBugs' XXE check looks within one method. Parsers never use
  `DocumentBuilderFactory` or `Transformer`. Writers use `XMLOutputFactory.newDefaultFactory()` only.
- **Layers** (PLAN §5.8): a NOTIFY body is a `propertyset`; `LastChange` is parsed as a second document after the
  first parse has unescaped it; `CurrentTrackMetaData` (DIDL, escaped again) as a third. A Browse `Result` is a DIDL
  document; each item's `r:resMD` text is itself a DIDL document, kept as a string (unescaped once, by the parse of
  `Result`) for passing on as metadata, and parsed only for its class and item id.
- **Bounds**: a document deeper than 32 elements or with more than 10,000 elements is rejected (`BadAnswer`), so a
  hostile speaker or spoofer can't make the parser work hard.
- **Tests** (each a fixture): an external entity (`file:///etc/passwd`), a billion-laughs expansion and a DOCTYPE
  with no entities, each also nested inside an escaped `LastChange` and inside a DIDL `r:resMD`: all **rejected**,
  and none reads a file or expands (asserted with a canary file in a temp directory). An `xi:include` element isn't
  a DTD, so it isn't rejected: it is **not followed** (StAX has no XInclude processing), which the canary file
  proves.

### Parsers

Each is a pure function from text to records, tested from fixtures.

- **`ZoneGroupStateParser`**. Accepts both roots, `<ZoneGroupState><ZoneGroups>…</ZoneGroups><VanishedDevices/>`
  and the older `<ZoneGroups>`. For each `ZoneGroup`: `Coordinator` and its `ZoneGroupMember`s with `UUID`,
  `ZoneName`, `Location`, `BootSeq`, `Invisible` and `IsZoneBridge`, and the `Satellite` children. Rooms are
  visible members (PLAN §5.3); invisible members, satellites and **bridges (`IsZoneBridge="1"`: a Bridge or Boost,
  never a room, whatever `Invisible` says)** are recorded as non-rooms. `VanishedDevices` are recorded **with their
  `reason`**. A `Location` must be `http://<host>:<port>/xml/device_description.xml` accepted by the
  `SpeakerEndpointPolicy`; a member with another `Location` is dropped and logged once by hashed id. If that member
  is a group's **coordinator**, the group's other members are still parsed and kept, with an unknown coordinator
  (4c shows them with `coordinator: null`): never a crash and never a dropped group.
- **`LastChangeParser`**: AVTransport (`TransportState`, `AVTransportURI`, `CurrentTrackURI`,
  `CurrentTrackMetaData`, `EnqueuedTransportURIMetaData`) and RenderingControl (`Volume` and `Mute` for channel
  `Master` only, `OutputFixed`). Unknown variables are ignored. The result is a partial `PlayerReport`: only what
  the event carries.
- **`DidlParser`**: `dc:title`, `dc:creator`, `upnp:album`, `upnp:class`, `r:streamContent`, item `id`. Radio
  track text comes from `r:streamContent`: split on the first `" - "` into artist and title, else all title.
  Sonos placeholders (`ZPSTR_CONNECTING`, `ZPSTR_BUFFERING` and any `ZPSTR_*`) are treated as absent. Every text
  goes through `DeviceText` (control characters and `$(` stripped, cut to 200) before it leaves the parser.
- **`BrowseParser`** (`Browse` of `FV:2`, `BrowseDirectChildren`, `RequestedCount` 100): `NumberReturned`,
  `TotalMatches`, and for each item its id, title, `r:type` (`instantPlay` or `shortcut`; absent is treated as
  `instantPlay`), `res` (may be **absent**, spike C3), `r:resMD` (string), and the `upnp:class` read from inside
  `r:resMD`. A **shortcut** favourite (a link into a music service's browse tree) is listed but never playable.
  Paging continues from `StartingIndex` until every match is read, at most 500 favourites.
- **`FaultParser`**, **`DeviceDescriptionParser`** (`modelName`, `UDN`; for the catalogue's model) and
  **`PropertySetParser`** (a NOTIFY body to an ordered map of property name to text).
- **Transport state mapping**: `PLAYING`, `PAUSED_PLAYBACK` → `PAUSED`, `STOPPED`, `TRANSITIONING`,
  `NO_MEDIA_PRESENT` → `NO_MEDIA`. Anything else is `STOPPED` and logged once per value.
- **Source kind** from the AVTransport URI (`SourceKinds`, pure):

  | URI prefix | `source` |
  |---|---|
  | `x-rincon-queue:` | `queue` |
  | `x-sonosapi-stream:`, `x-sonosapi-radio:`, `x-sonosapi-hls:`, `x-rincon-mp3radio:`, `aac:`, `hls-radio:` | `radio` |
  | `x-sonos-htastream:` | `tv` |
  | `x-rincon-stream:` | `linein` |
  | `x-sonos-vli:` containing `airplay` | `airplay` |
  | `x-sonos-vli:` otherwise (Spotify Connect and the like) | `connect` |
  | `x-rincon:` | the room is a group member; its source is its coordinator's |
  | `http:`, `https:` | `stream` |
  | empty | `none` |
  | anything else | `other` |

  The AirPlay and Connect forms are taken from public descriptions and checked in 4e (AirPlay check 1).

### Writers

- **`DidlWriter`** builds stream metadata with `XMLStreamWriter`: one `item` (`id="R:0/0/0"`,
  `parentID="R:0/0"`, `restricted="true"`), `dc:title`, `upnp:class` `object.item.audioItem.audioBroadcast`, and a
  `res` with `protocolInfo` (`http-get:*:audio/mpeg:*` for an mp3radio URI, `http-get:*:*:*` otherwise), and
  `<desc id="cdudn" nameSpace="urn:schemas-rinconnetworks-com:metadata-1-0/">SA_RINCON65031_</desc>` (the descriptor
  other clients send with a plain stream, so the speaker shows the title; hardware check 8 confirms it). The title is
  cut to 200 characters before writing. The resulting string becomes one SOAP argument, escaped again by
  `SoapEnvelopeWriter`: once per layer (PLAN §5.6).
- **Tests**: titles with `&`, `<`, `>`, `"`, `'`, `]]>` and non-ASCII round-trip exactly: parse the envelope, then
  the DIDL, and the title equals the input. A 250-character title is cut to 200. A favourite's `r:resMD` passed
  through the envelope writer and parsed back equals the original string (unescaped exactly once).

### Calls

`SonosCalls` implements the single calls on top of the SOAP client: `GetZoneGroupState`, `GetTransportInfo`,
`GetMediaInfo`, `GetPositionInfo`, `Play` (`Speed` 1), `Pause`, `Next`, `Previous`, `GetVolume`, `SetVolume`
(channel `Master`), `GetMute`, `GetOutputFixed`, `Browse`, `GetHouseholdID` (DeviceProperties), and the device
description GET. Each maps to a `CallResult` with its `Step`.

### Fixtures and the scanner

- **Fixtures are synthetic**, written from the public shapes of these documents (the UPnP AV specs and the
  documented Sonos variants) and the spike's counts; nothing is captured for 4a, because the owner is away and no
  PR before 4e may depend on hardware. 4e compares the parsers with real responses privately (a `real-device` test)
  and any difference becomes a 4f fix with a new synthetic fixture.
- **Under `src/test/resources/sonos/fixtures/`**:
  - topology: a stereo pair (one invisible member), a home-theatre room with sub and surrounds as `Satellite`s,
    a two-room group, a standalone room, the older `ZoneGroups` root, a Bridge or Boost (`IsZoneBridge="1"`),
    `VanishedDevices` entries with reason `sleeping` and with another reason, a member with a bad `Location`, and a
    **coordinator** with a bad `Location` (its members kept, coordinator unknown);
  - SSDP replies (text): two households, a reply whose `LOCATION` host differs from its source, a wrong port, a
    loopback, link-local and multicast `LOCATION`;
  - LastChange: AVTransport playing from the queue, radio with `r:streamContent`, radio with `ZPSTR_CONNECTING`,
    TV, line-in, AirPlay (`x-sonos-vli:` provisional), a group member (`x-rincon:`); RenderingControl volume, mute
    and fixed output;
  - property sets: ZoneGroupTopology, ContentDirectory with `FavoritesUpdateID` and `ContainerUpdateIDs`;
  - Browse `FV:2`: **one favourite per scheme in 4d's routing table** (each direct scheme, each queue scheme
    including `x-sonosapi-hls-static:` and `x-sonosprog-http:`, and an unknown scheme), a Sonos playlist
    (`file:///jffs/settings/savedqueues.rsq#3`), **two `instantPlay` favourites with no `res`** (one whose `r:resMD`
    class is a container, one a broadcast), a **`shortcut`** favourite, a favourite with `&`, `<` and `]]>` in its
    title, and a two-page result;
  - SOAP answers for every call, faults 402, 701, 711, 712, 714, 715, 716, 737, 800 and 501, an empty 401, a 403, a
    malformed body;
  - device description;
  - the XXE, billion-laughs, DOCTYPE and XInclude payloads.
- **Every value is fake:**
  - players are `RINCON_0000000000NN01400` (`NN` = `01` to `09`), SIDs `uuid:RINCON_0000000000NN01400_sub0000000001`;
  - households `Sonos_FAKEHOUSEHOLD000000000001` and `…002`;
  - addresses are RFC 5737 (`192.0.2.0/24`, `198.51.100.0/24`, `203.0.113.0/24`);
  - room names come from a placeholder list (`Lounge`, `Kitchen`, `Office`, `Bed 1`, `Bed 2`, `Guest Room`, `Den`);
    favourites, tracks, artists and albums from `Favourite 1`…, `Track 1`…, `Artist 1`…, `Album 1`…;
  - music-service descriptors and tokens use `0` for every account part: `SA_RINCON52231_X_#Svc52231-0-Token`,
    `sid=204&flags=8300&sn=1`, service item ids `0000000000000000`.
- **`SonosFixtureScanTest`** (on the scanner from 4a, `SonosFixtureScanner`) fails on anything else. It checks
  **every text file under `sonos-service/src/test/`** (fixtures, test sources and resources alike; the scanner's
  own tests generate their positive samples at run time, so they pass) for:
  - a `RINCON_` id (any case) not in the fake set, including inside SIDs, `x-rincon:` URIs and `SA_RINCON` tokens'
    player parts;
  - a `Sonos_` household id not in the fake set;
  - a 6- or 8-octet hardware address, any separator, and a 12-hex-character run that isn't part of a fake id
    (RINCON ids embed MACs; device descriptions carry `serialNum`);
  - an IPv4 address outside the RFC 5737 ranges (127.0.0.1 is allowed only in test sources, never fixtures), and
    an IPv6 address other than `::1` and the `2001:db8::/32` documentation range;
  - a URL whose host isn't an RFC 5737 address, `example.com`, `example.org` or a `.invalid` name;
  - an email address outside `example.com`, `example.org` and `.invalid`;
  - a `serialNum` other than the fake `00-00-00-00-00-0N:A` form;
  - an `sn=` other than `sn=1`, a `#Svc…-<x>-Token` whose `<x>` isn't `0`, and a `spotify:`, `ra.`, `pl.` or
    `x-sonos-http:` id that isn't all zeros;
  - a `ZoneName`, `roomName`, `friendlyName`, `displayName`, `dc:title`, `dc:creator`, `upnp:album` or
    `r:streamContent` value that isn't on the placeholder list (names are allow-listed, not scanned for, because no
    pattern finds a real room name).

  The scanner's own tests build their positive samples at run time (random hex), so no real-looking id is
  committed anywhere.
- **Private captures** (4e) go only to `sonos-service/private-captures/`, which this repo's `.gitignore` lists (4a
  adds the entry), and to the private folder on the box; never into `src/`.

### 4a tests

- **SOAP**: each call's exact envelope (action, argument order, escaping); each `CallResult` case; the overall
  deadline with a stalling `FakeSpeaker` (headers, then a body that never ends) → `TimedOut`, and the next call opens
  a new connection; the 2 MiB cap; the reset retry for idempotent calls and its absence for `Next`, `Previous` and
  `AddURIToQueue`; 401 and 403 → `ApiDisabled`; the log-capture test.
- **Fault mapping**: each row of the table, from fixtures.
- **Parsers**: every fixture above, each with its own named test; transport-state and source-kind tables, a test
  per row; `ZPSTR_*`; `r:streamContent` splitting; sanitising; the depth and element bounds; bridges never rooms;
  a coordinator with a bad `Location`; vanished reasons; `r:type` and shortcuts.
- **Records**: `toString()` of every fixture-built `Favourite`, `StreamTarget`, `PlayerReport` and `Player` carries
  no URI, token or address.
- **Secure XML**: the attack fixtures, at each layer; the factories are the JDK's default implementations.
- **Writers**: the round trips above.
- **Fixture scan**, and the scanner's own positive and negative cases.
- **`FakeSpeaker`** (test code, used from 4a on): a JDK `HttpServer` on `127.0.0.1:0` that serves fixtures per
  action, returns programmed faults and statuses, stalls on demand, records requests, and has the latches. 4b adds
  SUBSCRIBE, UNSUBSCRIBE and a raw-socket NOTIFY sender (the JDK client can't set `Host`, send a custom method body
  as a trickle, or lie about its length).

## 4b: discovery, subscriptions and the listener (`upnp.link`)

### Decided in the build (4b)

- **The seam**: the event service enum is `device.EventService` (not `Service`). `DeviceCalls` is the call surface
  (renamed from the 4a `SonosTransport`); `SonosTransport extends DeviceCalls` and adds status and listeners.
  `favourites(PlayerId from, Instant)` keeps the 4a signature. `HouseholdStatus` is (discovery, choice, households,
  playersFound, eventsSilent, eventingOff) and `DeviceStatus` is (players, online, apiDisabled, subscriptions,
  eventsSilent).
- **Failure kinds**: any `Unreachable` is a hard failure for health; `BadAnswer` is neutral. A missing or invalid
  `SEQ` on a NOTIFY gets 400.
- **SSDP** reads at most 256 datagrams per search and keeps at most 64 distinct (id, household, address) claims, in
  arrival order. A forged claim can therefore never displace a real one that came first, and a flood of them is
  bounded. Every distinct claim address is confirmed over TCP, all at once, within **one** total budget (the call
  timeout), so 64 claims naming dead hosts cost one timeout, not 64; the first confirmed claim of each household
  is the one kept. The bootstrap/last-known topology method is labelled `SEED`. The finder's result has one entry
  per speaker id: a speaker reached at two addresses (an SSDP reply and a seed, two seeds, a seed and a last known
  address) is listed once, at the address SSDP heard it on, else the first probed.
- **Stopping** (`SonosLink.stopScheduling`) stops everything scheduled: the probe, the reconciliation sweep and the
  spread reads it queued, the rediscovery and the sweep of expired leases. Subscription timers (renewals, retries,
  the initial-event check) run on until `unsubscribeAll`, which fences them.
- **Hub overflow**: `ListenerHub` and its `SerialExecutor` hold at most 1024 queued calls. When full, a call is
  dropped, a WARN is logged once per overflow episode, and an immediate resynchronisation is requested (one at a
  time): a full read of the topology and the favourites (ContentDirectory) on the anchor, every coordinator's
  AVTransport and every visible player's RenderingControl, so the listeners that missed a change hear the state
  again at once instead of after the next spread reconciliation. The reads can overflow a stuck queue again, so
  resynchronisations are spaced out: at most one per sixtieth of the reconciliation period (5 s), and one trailing
  resynchronisation when more overflows land inside that window.
- **Local address**: when neither `advertise-ip` nor a seed chose it, the choice is made again, once, against the
  first speaker of the first topology, before the first SUBSCRIBE; if that route gives nothing usable the first
  choice stays, with a WARN.
- **SEQ is per SID.** A lane follows its subscription's current SID and drops events of any other; the tracker is
  replaced when a renewal adopts a new SID. SEQ comparison uses 32-bit serial-number arithmetic: a value less than
  2^31 ahead of the last is newer (a GAP unless it is exactly the next, with 0xFFFFFFFF followed by 1), and
  anything else is old and dropped.
- **Backoff is not bypassed.** An `ensure` for an absent entry whose SUBSCRIBE retry is pending and whose address
  and boot sequence are unchanged does nothing; only the retry timer (or a changed address or boot sequence)
  sends the next SUBSCRIBE.
- **`GenaClient`** takes `Duration`s rather than deadlines, and hands the duration to the exchange as it is, so no
  clock is read for a call's limit (it takes no clock at all; neither does `SpeakerClient`, which takes a ticker).
- **Test seams** (package-private): `UdpRoute.Opener`, `SubscriptionManager.inFlight()`, `GenaClient.failure`.
- **Surefire and PIT** pass `-Dsun.net.httpserver.maxReqTime=5 -Dsun.net.httpserver.maxRspTime=5
  -Djdk.httpserver.maxConnections=64`, because the JDK reads them once and a test fake may create a server first.
  `NotifyServerFactoryTest` forks a JVM with none set and proves both a header trickle and a stalled body are closed
  by the factory's own defaults (the body case holds too, so no deviation).
- **CI**: a third PIT shard, `sonos-service-link` (`upnp.link.*`); every class lands in exactly one shard.

### Discovery (PLAN §5.2)

- **SSDP** through an `SsdpChannel` interface (send bytes, receive until a deadline). M-SEARCH for
  `urn:schemas-upnp-org:device:ZonePlayer:1`, `MX: 2`, sent **three times** 500 ms apart, replies collected until
  **3.5 s** after the first send (the last send's `MX` window plus slack). The production channel is a
  `MulticastSocket` bound to `sonos.ssdp-port` (1905) on the chosen interface. Its target address and interface are
  constructor parameters, so a CI test covers it with unicast on loopback; a `real-device` test sends real multicast
  in 4e.
- **A reply is accepted only if** its `LOCATION` is `http://<host>:<speaker port>/xml/device_description.xml`,
  `<host>` equals the datagram's source address (PLAN §5.2), and `<host>` passes the **address check** below. It
  yields the player id (`USN`), household (`X-RINCON-HOUSEHOLD`) and boot sequence. Anything else is dropped and
  counted, never logged with content.
- **A household counts only once confirmed over TCP.** The SSDP header is a claim anyone on the LAN can send, and a
  spoofed second household would leave every room unresolved. So a responder's household is counted only after a
  `GetHouseholdID` to its `LOCATION` host answers with the same household; an unconfirmed reply is ignored.
- **The address check** (`SpeakerAddresses`, pure, used for SSDP replies, seeds and every `ZoneGroupState`
  `Location`): reject loopback, `0.0.0.0/8`, `169.254.0.0/16`, `224.0.0.0/4`, the limited broadcast address, and
  the service's own advertise address. Each has a test.
- **Seeds**: if a round finds no *wanted* household, each `seed-ips` entry (an IP literal, speaker port implied) is
  asked for `GetHouseholdID` and the device description. A household is wanted if it is the one already chosen, else
  the pinned one, else any; so another household answering SSDP first, or SSDP confirming only households that are
  not the pinned one, does not stop the seeds (and then the last known addresses) being tried. With **no pin and
  no household chosen yet**, the seeds are probed even when SSDP found a household, so a neighbour's household that
  answers first is seen next to the seeded one and the choice is `AMBIGUOUS` rather than the neighbour.
- **Household choice** (PLAN §5.3): `sonos.household` is blank or a **hashed household id** (the `id` shown in
  `GET /v1/catalogue`'s `households`). Blank and exactly one household found: that one. Blank and several: none is
  chosen; every room is unresolved, `household/home.unresolved` has `household`, and the catalogue lists the
  households so the owner can pin one. A configured id that matches nothing: the same, with `household` unresolved.
  **Once chosen, the household is fixed for the life of the process**; another appearing later is logged once and
  ignored.
- **Then** `GetZoneGroupState` from any reachable player of the chosen household gives every player and its address
  (PLAN §5.2). Discovery reports `discovery: ssdp | seed | none`.
- **Rediscovery** runs only while no player of the household is reachable: SSDP, then seeds, then the last known
  addresses, with backoff from 5 s doubling to 5 minutes, reset on success.

### The local address

`LocalAddress.choose(advertiseIp, probeTarget, route)` is pure; `route` is the UDP `connect()` (production) or a
fake (tests).

- `advertise-ip` set (an IPv4 literal, checked at startup): use it, whatever its range.
- Otherwise the source address of a UDP `connect()` to a known speaker, or to `239.255.255.250:1900` before one is
  known. **Refused** unless `advertise-ip` names it: loopback, `0.0.0.0`, `172.16.0.0/12` (Docker bridges),
  `100.64.0.0/10` (Tailscale), `169.254.0.0/16`, and any IPv6 address (v1 is IPv4 only).
- When refused: logged at ERROR once with the reason and the `advertise-ip` hint; **eventing is off** (no
  SUBSCRIBE is sent), commands still work, state comes from the probe, and `household/home.eventsSilent` is true.
- The choice is logged at startup (address and why). Tests: each refused range, the override, the multicast
  fallback.

### The topology cache

- **Monotonic publication.** Every `GetZoneGroupState` takes `readSeq` from an `AtomicLong` **when the request
  starts**. `TopologyCache.offer(topology)` publishes only if its `readSeq` is greater than the published one, so a
  slow background read can never overwrite a command's newer synchronous re-read. Readers get an immutable
  `Topology` from a volatile field and never lock.
- **A discovered address is tagged with its read.** Discovery's confirmed address for a speaker is kept with the
  `readSeq` of the read made to it: bootstrap takes the number (`startRead()`), puts the entry under the cache's
  monitor and passes the number to `LinkedTransport.readTopology(from, deadline, seq)`, which publishes under it. The
  entry is not kept at all if the topology held is already as new. `addressOf` serves it only while its number is
  greater than the published topology's, so the read's own publication (the same number), or any later one,
  outranks it. After every read, in a `finally`, the entry is removed (and no newer one), so a speaker that did not
  answer, or a read that threw, never overrides the topology's address.
- **Background triggers** for a read, coalesced (below): a ZoneGroupTopology NOTIFY (a trigger only, never trusted
  as the payload, PLAN §5.3), reconciliation every **5 minutes**, discovery, and a call that found a player at an
  address that no longer answers.
- **A command's `readTopology(from, deadline)` is always a new, direct request** that publishes through `offer`;
  it never goes through `CoalescedReads` (joining a read already in flight could return a topology from before the
  command's own regroup). A command and its verifying re-reads ask **one fixed player, the room's own**, so their
  sequence numbers compare reads of one speaker's view; 4e measures how far different players' views lag each other
  (hardware check 19).
- **Our locks order only our own writers.** The Sonos app, another controller or a speaker's own handover can change
  the topology at any time; T, C and V serialise this service's commands against each other and nothing else.
- **Listeners never run on the publishing thread.** Topology listeners and `PlayerHealth` callbacks only enqueue
  work onto link virtual threads (SUBSCRIBE, browse, `register` and state updates happen there), and each catches
  and logs its own exceptions. A command thread that publishes a re-read while holding T, C or V therefore never
  does a listener's I/O. Test (with `FakeSpeaker`): a SUBSCRIBE held at the fake doesn't delay `readTopology`'s
  return.

### Player health

`PlayerHealth` holds each player's `online` and `apiDisabled`, fed by **every** call to that player, command calls
included (as hue's `BridgeHealth`). `SpeakerChecks` says when a player is checked. (Rewritten by ADR-0043: a
command's timeout used never to count, and a SUBSCRIBE's counted at once.)
- **A check** is the probe of one tracked player: transport state, volume and mute, in parallel. It is **silent** if
  at least one call timed out and none was answered. `Ok` and `Refused` bring the player online; 401, 403 and
  `BadAnswer` clear the count but do not bring it online.
- **A timeout of any other call**, SUBSCRIBE and renewal included, whoever's deadline ended it, only **asks for a
  check**. Exception: a read of what a speaker is playing (step 11) never touches health and asks for nothing,
  because a reload sends on that answer at once and noting it takes the health monitor.
- **Offline by silence:** two silent checks in a row, started at least 10 s apart, mark the player offline and
  trigger one topology read. After a first silent check the second is asked for.
- **Ordering:** results are ordered by when their call **started** or their check was **claimed**, never by when they
  ran or ended. A check takes one mark, of the player's counts and the ticker reading its spacing is measured from,
  when it is claimed, though the executor may run it later: what is heard in between outdates or voids its failures
  and another check is asked for (one extra check at worst, never a wrong offline). Any answer since the mark (a per-player counter), a changed address, or the player being
  dropped and tracked again makes a silence or a hard failure count for nothing, and a check is asked for instead. An
  answer that started before a counted silence or hard failure, or before the player was dropped and tracked again,
  does not set it online; again a check is asked for and decides. A command of several SOAP calls has one mark, taken
  at its start (ADR-0043 says why).
- **A SUBSCRIBE or renewal whose failure to connect does not count** leaves the player as it was, so it is retried
  with the SUBSCRIBE backoff; one that counts waits for the player's return.
- **Hard failures** (`CONNECT_REFUSED`, `NO_ROUTE`, a second `RESET`, a SUBSCRIBE or renewal that fails to connect)
  mark offline at once: an honest 503 beats a 202 that fails, and coming back is what resubscribes.
- **How often:** one check at a time per player. A request within 10 s of the last start becomes one trailing check
  at that start + 10 s. A player that is newly tracked, goes offline or comes back is also checked every 10 s for 2
  minutes; after that the 60 s probe goes on visiting it, offline or not, for as long as the topology names it. The
  probe always runs, or joins a running check, and counts as one. Every check makes the drift comparison. The quick
  checks, and every other check but the probe's, trigger no topology read of their own.
- **Signs of life:** a NOTIFY accepted for a live subscription, or a discovery reply naming the player, never sets it
  online (both can be spoofed). If the player is offline or has a silent check counted, it asks for a check **at
  once**, past the 10 s spacing, at most one every 2 s with one trailing. A sign of life after a call or check started
  voids its silence or hard failure (and that of all else started before that sign), and the check asked for decides
  instead. Only one sign voids anything until the player next answers.
- **Which signs there are:** a NOTIFY needs a live subscription, which an offline player does not have, and a search
  runs only while **no** player is online. So one lost speaker among several is found by the checks: within about
  10 s in the first 2 minutes, then within 60 s. An offline player whose address or boot number changes in the
  topology is checked at once.
- **Asking** only enqueues: outside the health monitor, no command lock, never throws, nothing after stop or once
  the player has gone. Taking the mark that orders a result takes no lock.
- **Back online** only on our own successful call to that player (a SOAP answer, or a SUBSCRIBE or renewal accepted).
  **Never from a NOTIFY**: NOTIFY content is a display hint only (PLAN §5.8), and a spoofed one must not bring a
  player back. A NOTIFY only asks for a check (above).
- **`apiDisabled`** on 401 or 403 from SOAP or SUBSCRIBE; logged once at WARN with a pointer to SETUP.md
  (Connection Security in the Sonos app, PLAN §5.7); cleared by the next success.
- **Availability log.** A player going offline, and coming back, is logged at INFO by its hashed id (never an
  address, UDN or RINCON), at INFO and not WARN (portables sleep and players reboot, so offline is normal):
  "went offline" at most once per player per minute (a flapping player cannot flood the log), and "back online" only
  after an offline that was logged. An offline held back inside the minute is written as "still offline" by that
  player's next update after the minute (the probe visits offline players too) if it has not come back, so the log
  never ends on "back online" for an offline player. A player that was never online since it was tracked logs
  nothing. A hashed id maps to a room through `GET /v1/catalogue` (for reading these logs in the 4e session).
- On every change, `statusChanged(player)` goes to the listeners; returning online also triggers `ensure` for its
  subscriptions and a full read of each service. The full reads are at least 10 s apart for each player
  (ADR-0043): more returns inside that time become one read at its end.

### Subscriptions (GENA, PLAN §5.7)

- **What is subscribed**: AVTransport and RenderingControl on **every visible player**; ZoneGroupTopology and
  ContentDirectory on **one anchor player**: the online visible player with the lowest hashed id when the anchor is
  first chosen. **The anchor is sticky**: it stays the anchor for as long as it is in the topology and online (a
  lower id appearing, or a resync, never moves it); it moves only when it goes offline or leaves the topology, and
  both its subscriptions move with it. Only the resync that brings the subscriptions in line with the topology
  moves it; the paths that merely ask for the anchor (the topology trigger, the recovery sweep, the status-change
  reads) call `Anchors.peek`, which answers as a choice would but remembers nothing. Event paths:
  `/MediaRenderer/AVTransport/Event`, `/MediaRenderer/RenderingControl/Event`, `/ZoneGroupTopology/Event`,
  `/MediaServer/ContentDirectory/Event`.
- **SUBSCRIBE** sends `CALLBACK: <http://<advertise>:<event-port>/notify/<token>>`, `NT: upnp:event` and
  `TIMEOUT: Second-1800`. **`<token>` is 32 random hex characters from `SecureRandom`, new for every SUBSCRIBE**
  (interpretation 9). Renewal sends `SID` and `TIMEOUT` only. The returned `TIMEOUT: Second-N` is read (60 ≤ N ≤
  86400, else 1800 is assumed and logged), and renewal is scheduled at **80% of N** (PLAN §5.7).
- **One SID per (player, service)** (spike C4). `SubscriptionManager` keeps one entry per key, in one state:

  | State | Meaning | On `ensure` | Next |
  |---|---|---|---|
  | `Absent` | nothing held | SUBSCRIBE with a new token → `Subscribing` | |
  | `Subscribing(token)` | SUBSCRIBE in flight | nothing | 200 → `Active`; 401/403 → `Absent` + apiDisabled; connect failure → `Absent` + hard failure; other → `Absent`, retried with backoff 1 s doubling to 5 minutes |
  | `Active(sid, token, lease)` | live | nothing | the renewal timer, at `renewFraction` (80%) of the lease → `Renewing` |
  | `Renewing(sid, token)` | renewal in flight; a NOTIFY of the old SID is queued, one of **another** SID is **held** (as in `Subscribing`) | nothing | 200 → `Active` (same SID: held events are discarded; a different SID is adopted: in the same step, under the lock, as the entry becomes `Active` under it, the lane follows it and the held events of it are queued (the rest dropped), the initial-event check is armed again and the subscription counts as heard from if a held event carried the SID; then the lane's processing is resumed and a full read is made); **412 → `Absent`, then SUBSCRIBE at once**; connect failure → `Absent` + hard failure; timeout → one retry after 10 s, then `Absent`. **Every `Renewing` → `Absent` move except 412 keeps the old SID as a *lapsing* SID** (below) |

  - Transitions happen under the manager's lock, which is never held during I/O. Each entry carries a generation;
    a result for an older generation is discarded (and its SID unsubscribed, best effort).
  - **Lapsing SIDs.** A failed renewal doesn't end the speaker's lease, which still runs to its end. So when a
    renewal fails (connect failure, or the timeout retry exhausted) the old `(sid, lease)` is kept in the
    manager's lapsing set until the lease has ended (on either clock, see "Monotonic deadlines"). When the entry's next SUBSCRIBE succeeds, the lapsing SID for
    that key is unsubscribed, best effort, and removed; a 412 answer or the lease having ended (on either clock) removes it silently. A
    NOTIFY to a lapsing SID's token is answered 412, so the speaker drops it. **A lapsing SID belongs to the
    address that granted it**: when its entry's address changes (re-subscribed or synced to a new address) the
    lapsing SIDs are discarded with no request, since an UNSUBSCRIBE would reach whatever now has the old address.
    When its entry is dropped because it is no longer wanted while the player is still there at the same address
    and online, they are unsubscribed with the live SID.
  - **Re-subscribe triggers** (PLAN §5.7): a renewal's 412; the lease ending (on either clock) without a successful renewal; a
    player's address or `BootSeq` changing in the topology (the entry is dropped locally and re-created: the old SID
    died with the reboot, or lives at an address that may now be another device); the anchor moving.
  - A player that leaves the topology has its entries dropped locally, with no UNSUBSCRIBE.
  - **An anchor move drops the old anchor's ZoneGroupTopology and ContentDirectory entries with an UNSUBSCRIBE** of
    each live and lapsing SID, as calls the shutdown waits for (so a moving anchor leaks no lease on the speaker),
    but only if the old anchor is still in the topology at the same address **and online**: an offline former
    anchor gets no request (it would only cost time).
  - **Shutdown** (PLAN §3.3 step 5): under the lock the manager is marked closed and every entry's generation is
    bumped, so no `ensure`, renewal or re-subscribe starts and a late result from a SUBSCRIBE or renewal already in
    flight can't reactivate an entry. Every SID held by an `Active` **or `Renewing`** entry, and every unexpired
    **lapsing** SID, is then unsubscribed in parallel, best effort, within **2 s in total**. A SUBSCRIBE or renewal that answers inside that 2 s with a SID
    is a stale-generation result, so that SID is unsubscribed too; one that answers later is left to expire. An
    UNSUBSCRIBE queued by a drop before shutdown but not yet started when the book closes is still sent, within what
    is left of the 2 s.
  - **A second UNSUBSCRIBE is deliberate.** When a drop with release, or the shutdown, unsubscribes the live SID of
    a `Renewing` entry, the renewal still in flight may be granted that same SID. Its late answer is a stale result,
    and a SID it grants is unsubscribed, as any other. The second UNSUBSCRIBE is the safety net for the first one
    failing (a timeout, an unreachable speaker, a spent shutdown budget); when the first worked, the speaker answers
    412, which is expected and logged at DEBUG, not as a warning. No bookkeeping decides whether to skip it.
  - **A held event is held under the lock.** A NOTIFY with another SID than a `Renewing` entry's is placed in the
    lane's held list in the same step that decides to hold it, under the book's lock, which the renewal's adoption
    also takes. So the adoption queues it ahead of every event that arrives after the adoption; the first event of
    the new SID is never behind the second.
- **The SUBSCRIBE/initial-NOTIFY race.** The speaker sends its first NOTIFY (SEQ 0, the full state) at once, on
  another connection, so it can arrive **before** the SUBSCRIBE response is parsed (spike C4: within 0.5 s). With
  SID-only matching that NOTIFY would get 412 and the speaker would drop the brand-new subscription. The token
  fixes it: a NOTIFY to a token in `Subscribing` is accepted and **held** (its lane is paused) until the response
  arrives. If the response's SID equals the NOTIFY's, the held events are processed; if it differs or the
  SUBSCRIBE fails, they are discarded and a full read is scheduled. A **renewal** has the same race when the speaker
  answers it with a new SID: while it is in flight the token is accepted for any SID, and a NOTIFY of another SID is
  held until the renewal's result keeps or drops it (rule above). Once the subscription is `Active`, a NOTIFY of any
  SID but its own is refused (412), decided under the book's lock at delivery.
- **Initial event missing**: no NOTIFY within **10 s** of an `Active` subscription's start → a full read of that
  service, and the subscription counts as *silent*. `household/home.eventsSilent` is true while any subscription
  is silent (a NOTIFY to it clears it). That is the field that says "check ufw 3400/tcp and `advertise-ip`".
- **A SUBSCRIBE the speaker refuses or does not answer** (a timeout, a 412 or any other status, whether it is the
  first SUBSCRIBE or the fresh one after a renewal's 412, or a renewal that failed and is retried) leaves the key
  with no events until a retry is granted, so it is flagged *silent* at once, in the same step as the retry is
  scheduled (`eventsSilent` goes true and the household is told). A 401/403 or a connect failure is not retried, and
  player health already reports it. The first refusal of a key is logged at WARN with the result kind (never the SID,
  token, callback URL or an address) and the next ones are not, until the key is granted: then one INFO says so. The
  first event clears the silence as ever. A grant that follows refusals still makes its full read once if it hears
  nothing in time, though the key was silent already. One INFO says the key is no longer silent, on whichever path ends it (the first event, a renewal that adopts a held event, the sweep, a failure that is not retried), once per episode; dropping the key or closing the book ends an episode with no line. A
  subscription that is granted but hears nothing in time (no refusal before it) logs a WARN pointing at the
  firewall, and the same INFO on its first event.
- **Discovery logs** one INFO when an attempt finds no speaker, once per run of misses (a find resets it), with the
  longest wait.

### The NOTIFY listener (PLAN §5.8)

- **JDK `HttpServer`** on `0.0.0.0:<event-port>`, one context `/notify/`, a virtual-thread executor behind a
  **semaphore of 32**: a request that can't take a permit at once gets **503** and the connection is closed, before
  any body is read.
- **Checks, in this order**, each with its status:
  1. a permit (503);
  2. method `NOTIFY`, else **405** (`OPTIONS` included);
  3. path `/notify/<32 hex>`, else 404;
  4. `Host` exactly `<advertise-ip>:<event-port>`, else 403 (spike C4: an IPv4 literal with the port);
  5. the remote address is a known player's host in the current topology, else 403;
  6. `NT: upnp:event` and `NTS: upnp:propchange` present, else 400;
  7. the token is known, else **412**: a speaker still sending to a previous process's subscription drops it;
  8. the `SID` header equals the token's subscription's SID (or the subscription is `Subscribing`, above), else
     412;
  9. the remote address equals that subscription's player address, else 403;
  10. a `Content-Length` over **256 KB** (provisional: 4e measures the largest real NOTIFY, check 22) → 413 without
      reading; a chunked body is read up to 256 KB, then 413. A 413 on a request that passed checks 7–9 (a verified
      subscription) is a lost event: it counts as a **gap** (full read) and logs the size, never the body;
  11. the request completes within **5 s**, headers included (below);
  12. 200 at once; processing is asynchronous.
- **The checks are a pure class**, `NotifyChecks`, taking the method, path, headers, remote address and the
  current subscriptions and topology, and returning the status. It is tested exhaustively on synthetic addresses
  (all fakes share 127.0.0.1, so address cases can't be tested through sockets); the socket tests cover only the
  wiring.
- **Time and connection limits come from the JDK.** On JDK 25, `sun.net.httpserver.maxReqTime`, `maxRspTime` and
  `jdk.httpserver.maxConnections` are `static final` in the server implementation, read once by the first
  `HttpServer` the JVM creates, and `maxReqTime` covers the header phase too (a slowloris that trickles headers is
  closed, which no handler-level timer could do). So in 4b **the listener's factory** sets
  `sun.net.httpserver.maxReqTime=5`, `sun.net.httpserver.maxRspTime=5` and `jdk.httpserver.maxConnections=64`,
  **each only if not already set**, before it calls `HttpServer.create`. Surefire's `argLine` sets the same values
  for the module's tests (test fakes may create an `HttpServer` first). A test in its own forked JVM proves a client
  that trickles its headers is closed at the limit and its permit released. There is no handler-armed close and no
  fallback.
- **Ordering**: each subscription has a **lane**: events are processed in arrival order, one at a time, on a virtual
  thread. A lane holds at most 16 events; an overflow discards the event and marks a gap (full read). A lane is
  paused while its subscription is `Subscribing`.
- **SEQ** per SID: the first event of a new SID with SEQ 0 is the starting state (no extra read). Then `SEQ = last
  + 1` is applied; `SEQ ≤ last` is dropped as old or duplicate; a **gap** (`SEQ > last + 1`, or a first event with
  SEQ above 0) discards that event's content, sets `last = SEQ` and schedules a full read. SEQ wraps from
  4294967295 to 1 (UPnP), which counts as `last + 1`.
- **Content is a hint.** A parsed event becomes a `playerReport`, `topologyChanged` trigger or `favouritesChanged`
  trigger. It never marks a player online, never changes the household, and never runs a command. A body that
  fails to parse is logged by size only and schedules a full read.
- **Logging**: never a body, URI, SID or token; the player's hashed id, the service and the outcome only.
- **Its own liveness check** (`sonos-notify-listener`: started and not stopped, and the semaphore not exhausted for
  more than 60 s). It lives outside Spring MVC, so 4c stops it as a **`SmartLifecycle` phase** in the order under
  "Lifecycle"; there is no JVM shutdown hook (its order against Spring's would be undefined).

### Full reads, the probe and reconciliation

- **`CoalescedReads`**, per (player, service): `Idle`, `Running` or `RunningWithPending`. A request while
  `Running` makes it `RunningWithPending`; any further request changes nothing. When the read ends, a pending one
  starts. So a burst of any size causes **at most two** reads (PLAN §5.7). Reads run on virtual threads.
- **A full read never overwrites a newer event.** Each (player, service) has a counter bumped on every NOTIFY that
  is applied. A full read captures the counter when it starts and **discards its result** if the counter has moved
  by the time it ends (the newer event is already applied; if it was partial, the next probe catches any drift).
  Test: a read held at the fake, a NOTIFY applied meanwhile, the read released → its result is dropped.
- **What a full read is**: AVTransport: `GetTransportInfo`, `GetMediaInfo` and `GetPositionInfo`;
  RenderingControl: `GetVolume`, `GetMute` and `GetOutputFixed`; ZoneGroupTopology: `GetZoneGroupState`;
  ContentDirectory: `favouritesChanged()` (4c's cache re-browses, coalesced in its own right).
- **The probe** (`sonos-link` scheduler, every **60 s**): for **every visible player** (not only coordinators:
  interpretation 8), `GetTransportInfo`, `GetVolume` and `GetMute`, in parallel, each with its own 5 s deadline.
  Results feed `PlayerHealth` (a silent check, above, counts once; any answered call is not silent). The same
  check is also made between probes, when `SpeakerChecks` says so ("Player health"). If a coordinator's transport state or any player's volume or mute differs from what the listeners were
  last told, a full read of that service is requested. This is what recovers **lost NOTIFYs** that change transport
  state, volume or mute within a minute.
- **Reconciliation** (every **5 minutes**, through the coalescer): `GetZoneGroupState`, plus a full AVTransport read
  of every coordinator and a full RenderingControl read of every visible player, spread evenly over the period so
  the speakers see no burst. The probe can't see a lost NOTIFY that changed only metadata, source or the
  fixed-volume flag, so those fields are repaired within 5 minutes by this sweep. A sweep read is an ordinary full
  read: it is discarded if a NOTIFY was applied while it ran.
- **Recovery cases**, each with a test:
  - a SEQ gap → full read;
  - a lost NOTIFY with no gap (the last event of a burst) → the probe's mismatch → full read;
  - a lost NOTIFY that changed only track metadata → the probe sees no mismatch → reconciliation's full read repairs
    it (tested with the manual clock); a lost NOTIFY that changed only mute → the probe's `GetMute` differs from
    what was told → a RenderingControl full read within a minute;
  - a lost topology NOTIFY → reconciliation;
  - a speaker that rebooted → `BootSeq` change → re-subscribe; its old SID's renewal gets 412 → fresh SUBSCRIBE;
  - a speaker that vanished → its calls and the probe fail → offline; the topology drops it or lists it in
    `VanishedDevices` → 4c marks its room `gone`, **except** a `VanishedDevices` reason of `sleeping` (a portable
    speaker asleep), which keeps the room registered with `online: false` (commands get 503, not 404; owner question
    6, default offline). After a restart there is no earlier catalogue to remember the room's key, so a sleeping
    portable is rebuilt only from a **pin** whose id matches it (the pinned key, the name taken from the key); an
    unpinned portable asleep at startup stays unregistered (commands get 404) until it wakes;
  - a speaker that returns → the probe succeeds → online → `ensure` → full reads;
  - a changed address → re-subscribe at the new one;
  - the anchor gone → ZoneGroupTopology and ContentDirectory move to the next anchor;
  - a command's call refused at a player's address → a topology read (the PLAN §8 "lost delete" equivalent).
- **Liveness** (`sonos-link`): the scheduler records progress on each tick; the check fails if no tick for 3 minutes.

### Status for health

`DeviceStatusProvider` (4c wires it): `players`, `online`, `apiDisabled`, `subscriptions` and `eventsSilent` as
counts or flags; never addresses or ids.

### 4b tests

On `ManualClock`/`ManualScheduler` with fakes, except where a socket is the point:
- **SSDP**: the parser from fixtures; `LOCATION` host mismatch and wrong port dropped; three sends; the 3.5 s
  receive window; two households; seeds when SSDP finds nothing or only households that are not wanted, and with no pin and nothing chosen; the production channel covered by a unicast
  loopback test.
- **Address check**: each rejected range and the own advertise address, for SSDP and for `ZoneGroupState`.
- **Household choice**: one, several, a pinned id, an unknown pinned id, a second household appearing later, and a
  spoofed reply whose `GetHouseholdID` doesn't confirm it (ignored, the real household still chosen).
- **Local address**: every refused range, the override, the multicast fallback, eventing off when refused.
- **Topology cache**: an older `readSeq` finishing later doesn't overwrite a newer one; listeners told once per
  publication; a command's `readTopology` is a new request even while a background read is in flight; a SUBSCRIBE
  held at the fake doesn't delay `readTopology`'s return; a listener that throws is logged and the others still run.
- **Player health**: each hard failure; one silent check isn't offline, two ten seconds apart are; a command's or
  SUBSCRIBE's timeout only asks for a check; results ordered by their start; back online only on our own success; a
  NOTIFY never brings a player online, it asks for a check; apiDisabled set and cleared.
- **Subscriptions**: every row of the state table; renewal at 80% of the returned timeout; a different SID on
  renewal; **a burst of 20 topology events causes no duplicate SUBSCRIBE**; a stale generation's result is
  discarded and unsubscribed; address and `BootSeq` changes re-subscribe; the anchor moves; shutdown unsubscribes
  everything within 2 s (a fake that never answers one UNSUBSCRIBE doesn't hold the rest); shutdown during a held
  renewal unsubscribes that SID, and the renewal's late 200 doesn't reactivate the entry; shutdown during a held
  SUBSCRIBE unsubscribes the SID it returns inside the 2 s, and no `ensure` starts after close; a renewal that fails
  to connect, and one whose timeout retry is exhausted, leave a lapsing SID that shutdown unsubscribes, that the
  next successful SUBSCRIBE unsubscribes, and that is forgotten once its lease has ended.
- **The race**: SUBSCRIBE response held; NOTIFY SEQ 0 sent; response released with the same SID → the event is
  applied; with a different SID → discarded and a full read; SUBSCRIBE failing → discarded.
- **`NotifyChecks`**: every check and status in order, on synthetic addresses.
- **Listener** (raw-socket client against the real `HttpServer`): the wiring of each status; trickled headers
  closed at the limit (forked JVM); 33 concurrent requests → the 33rd gets 503; oversized `Content-Length` → 413
  unread; chunked over the cap → 413; a 413 on a verified subscription schedules a full read; XXE in a body
  rejected and the lane survives; the system properties are set only when unset.
- **Full reads against events**: a held read whose counter moved is discarded.
- **Lanes and SEQ**: order kept; overflow → gap; old and duplicate dropped; gap → full read; wrap-around; a new SID
  with SEQ 0 and with SEQ 5.
- **Coalescer**: 100 requests while the first read is held → exactly two reads; requests after both end start a new
  one.
- **Probe**: a mismatch requests a full read, a match doesn't; members' transport isn't compared; an offline
  player's probe success brings it online and re-subscribes.
- **Initial event missing** → full read and `eventsSilent`; a NOTIFY clears it.
- **Recovery**: each case in the list above.
- **Liveness**: the link check fails when ticks stop; the listener check fails when stopped.

## 4c: the service

### Decided in the build (4c)

- **Household id** keeps 4b's `sonos-household:` prefix (the text above said `sonos:hh:`).
- **Model** is read by `DeviceCalls.model()` (the device description) and cached in the catalogue by `ModelReader`.
- **`HouseholdStatus.chosen`** was added. A household's `players` is known only for the chosen household, and
  `household` is listed unresolved for `PIN_UNMATCHED` and `AMBIGUOUS`.
- **"Household API disabled"** at enqueue means every known player is api-disabled; the `household/home`
  `apiDisabled` flag means any player is.
- **Favourites**: `playable` is `Favourite.playable()`; `streamTitle` is always null in 4c.
- **Refusals**: the `Step` enum has no set-uri yet, so 800 and every non-load refusal map to `not-available`.
- **`StateLock`** is an interface in `room`, implemented by `HouseholdLocks.stateLock()`, so `room` does not depend
  on `command`. The link thread marker is `device.LinkThreads`.
- **The relative 5 s lock budget** is measured from the start of execution. Lock waits park on real time, so the
  "relative command parked for V" scenario uses a 20 ms command deadline.
- **The lock API is callback-shaped** (SonarCloud S2222: a lock handed out and released elsewhere cannot be seen to be
  released on every path). There is no `Hold`: `HouseholdLocks` takes a lock, runs a `Body<R>` and releases it in a
  `finally`, in one method (`locked`), with the same rules, per-thread record and checks as before:
  `underTopologyRead(deadline, body)`, `underTopologyWrite(deadline, body)`, `underCoordinator(player, deadline, body)`
  and `underVolume(player, deadline, body)`. A `Body<R>` returns `R` and may throw `LockWaitException` and
  `InterruptedException`; holding two locks is nesting the calls, in the lock order
  (`underTopologyRead(d, () -> underVolume(p, d, body))`). The one exception, the downgrade, is one call:
  `writeThenRead(deadline, writePart, readPart)`. `writePart` runs under T write and **returns the coordinator**;
  that C is taken under the write (`tryLock(0)`), then T is downgraded (read acquired before write is released,
  so no writer gets in), then `readPart` runs under T read and C, and everything is released when the call ends.
  **4d** builds its play-with-members and `group` commands on `writeThenRead` (the write part does the regroup and
  re-read, applies the topology, and returns R's coordinator) and on `underTopologyWrite` for a plain write; a
  command that takes a C after a refusal re-read uses `underCoordinator` with `Run.commandDeadline()`. A command
  that waits for older commands (`OlderCommands`) does it before any of these, holding nothing.
- **Production network beans** (`linkSettings`, `speakerEndpointPolicy`, `ssdpChannel`) are `@Profile("!test")`,
  so tests supply their own. `startAssembler` injects `SonosTransport`, so tests can substitute `FakeSonos`.

### Packaging and the image

- `spring-boot-maven-plugin`, `SonosServiceApplication`, and the `ServiceDescriptor` bean (`sonos`).
- `image.yml`'s build-only matrix gains `sonos-service` with `port: "8781"`. The Dockerfile's pom-only prefetch
  already compiles the pom tree, so nothing else changes there. `compose.yaml` and `scripts/deploy.sh` gain
  `sonos-service` in 4e, together, and so does the publish matrix. Adding them together is necessary but **not
  enough** for rollback (corrected 2026-12-07, STEP-5 5d): `deploy.sh` rebuilds the rollback override only from
  `release.json`'s previous images, so a module new in the release falls back to the `set-by-deploy-sh` tag, fails to
  pull, and takes hue down with the failed rollback. 4e (or 5d, whichever lands first) fixes `deploy.sh` so a
  rollback removes the modules with no previous image and waits only on the ones it restored, with a
  `deploy.test.sh` case.

### Keys, ids and pins (PLAN §3.1, §11 Q3)

- **Room keys** derive from the visible player's `ZoneName` with 4.0's `KeyDerivation`. **Favourite keys** (the
  alias in `/favourites/{alias}`) derive from the favourite's title the same way.
- **Ids** (4.0's `DeviceIds`): a room's is `DeviceIds.of("sonos:", <RINCON UUID>)`; a favourite's is
  `DeviceIds.of("sonos:fv:", <item id>)`; a household's is `DeviceIds.of("sonos:hh:", <household id>)`.
- **Pins** map a key to an id, as hue's do:

  ```yaml
  sonos:
    pins:
      rooms: {lounge: "3f9a0c1d2e4b5a69"}
      favourites: {radio_one: "0123456789abcdef"}
  ```

  The rules are hue's, through 4.0's `PinChecks`: a pin renames and wins a collision; two names deriving one key
  leave both unresolved unless pinned; a pin matching nothing is listed in `household/home.unresolved` and logged;
  malformed or duplicate pins fail startup.
- **Renames** log `INFO key changed kind=rooms from=<old> to=<new>` (never a device name) and emit
  `catalogue-changed`.
- **Never unregistered** (as hue, STEP-3): a room whose player leaves the topology (or is listed in `VanishedDevices`
  with any reason but `sleeping`) stays registered with reported `{"id": …, "online": false, "gone": true}`; its
  commands get 404; it comes back if the player returns. A `sleeping` player's room stays registered with
  `online: false` and no `gone`, so its commands get 503 (owner question 6). A favourite that disappears simply leaves
  the cache (favourites have no queue). New rooms are registered **before** the catalogue that names them is published.

### The catalogue and the favourites cache

- **`GET /v1/catalogue`**, served from memory, never causing speaker traffic:

  ```json
  {"rooms":[{"key":"lounge","id":"…","name":"…","model":"…","coordinator":"lounge","volumeCap":60}],
   "favourites":[{"key":"radio_one","id":"…","name":"…","type":"radio","playable":true}],
   "households":[{"id":"…","players":4,"chosen":true}],
   "unresolved":[{"kind":"rooms","id":"…","reason":"collision"}]}
  ```

  - `model` is the device description's `modelName`, read once per player (null until read);
  - `volumeCap` is the room's effective cap (below);
  - a favourite's `type` comes from the class in its `r:resMD`: `radio` (`audioBroadcast`), `playlist`
    (`playlistContainer`, Sonos playlists), `album`, `artist`, `track` (`musicTrack`), `container` (any other
    container), `other`. `playable` is true when 4d's routing (below) knows how to play it;
  - names pass through `DeviceText`.
- **`catalogue-changed`** on `household/home` (PLAN §3.4) when the set of keys, a name, a model, a cap, a favourite's
  type or playability, the households or the unresolved list changes. The first catalogue emits one too (as hue).
- **`FavouritesCache`** (PLAN §5.5) refreshes, through its own coalescer (one in flight, at most one pending):
  - on the first topology;
  - on `favouritesChanged()` (a ContentDirectory NOTIFY whose `FavoritesUpdateID` changed, or whose
    `ContainerUpdateIDs` names `FV:2`);
  - every `sonos.favourites-refresh` (default 10 minutes);
  - **once** when an enqueue misses an alias (the enqueue still answers 404 at once).

  The cache serves the catalogue and the enqueue check only. **A play never trusts it** (4d).

### Reported state

- **A room** (PLAN §5.1, with interpretation 4):

  ```json
  {"id":"…","online":true,"apiDisabled":false,"coordinator":"lounge","members":["kitchen","lounge"],
   "playback":"PLAYING","volume":25,"muted":false,"fixedVolume":false,
   "track":{"title":"…","artist":"…","album":null},
   "source":"radio","favourite":"radio_one","streamTitle":null}
  ```

  - `members` is every room of the room's group **including itself**, sorted by key; a standalone room has
    `members: [self]` and `coordinator: self`. A room without a key (unresolved) is left out of `members`, and
    `coordinator` is null if the coordinator has no key.
  - `playback`, `track`, `source`, `favourite` and `streamTitle` of a member come from its coordinator.
  - `favourite` is the alias while the coordinator's AVTransport URI matches a cached favourite's URI or the one
    4d played; `streamTitle` is the caller's title while the URI is the one 4d's `stream` set. Neither ever shows
    the URI (PLAN §3.5); the match is done in memory.
  - `gone` appears only when true.
  - `track` is null when nothing is known.
- **`household/home`** is registered at startup with `id: null`:
  `{"id","online","playersFound","discovery","apiDisabled","eventsSilent","unresolved"}`. `online` is true while
  any player of the household is online; `apiDisabled` while any player reports it. `unresolved` is a sorted list
  in hue's format (`<kind>/<id>` and pin keys), plus `household`, `default-coordinator` and
  `max-volume-per-room/<key>` when those can't be resolved.
- **`RoomStates`** (the assembler) keeps the latest parts per player (transport, track, URIs from the coordinator;
  volume, mute and fixed output from the player itself; health) and the current topology, builds each room's record,
  and calls `queues.updateReported` **while holding its own lock**, so two threads can't publish a room's states out
  of order. It never does I/O under that lock. It applies a topology only if its `readSeq` is at least the last
  applied one.
- **A state event only when the state changes** (PLAN §3.4): the same NOTIFY twice, and the radio metadata churn
  every 10 s (spike C4), emit nothing. A test feeds both.

### Families and the projection

| Family | Value (reported field names) | `settledBy` |
|---|---|---|
| `volume` | `{"volume": n}` | equal |
| `grouping` | `{"coordinator": key or null, "members": [keys]}` | every desired member is in the reported `members`; a one-member desired value needs a one-member report; a non-null desired `coordinator` must be equal |

`desired` for `grouping` is a **subset** value, because a pure spec can't know the whole group a join will create:
`group(to=X)` wants `{"coordinator": null, "members": [self, X]}`. The executor's `Succeeded(applied)` then carries
the room's real grouping from its re-read (PLAN §5.4a: the resolved coordinator is the applied value), so settling
matches at once.

### The lock layer (PLAN §3.3)

This is the riskiest part of step 4. 4c builds it whole and uses its read side; 4d adds the write side's users.

**The locks.** `HouseholdLocks`, one instance for the household:
- **T**, the topology lock: one `ReentrantReadWriteLock`, **fair**, so writers run in arrival order ("topology
  commands run in the order they reach the write lock", PLAN §3.3) and readers can't starve a writer;
- **C(p)**, the coordinator lock: a fair `ReentrantLock` per coordinator `PlayerId`, for whole transport
  sequences;
- **V(p)**, the volume lock: a fair `ReentrantLock` per coordinator `PlayerId`, separate from C, for every volume
  write.

The C and V maps are `ConcurrentHashMap.computeIfAbsent` and never shrink (bounded by the players ever seen).

**The rules.** `HouseholdLocks` keeps a per-thread record of what the thread holds and throws
`IllegalStateException` on a violation, so a wrong order fails a test instead of deadlocking one day. It enforces
rules 1–4, 6 and 7, and levels 3 and 4 of rule 5 (W, and the `RoomStates` lock, which is taken through
`HouseholdLocks` too). Rule 5's
levels 5 and 6 are STEP-2's platform locks, and rules 8 and 9 hold **by structure**: ArchUnit forbids `upnp..` and
`room` from depending on `command`, link threads come from the link's thread factory, which marks them with a
thread-local that `HouseholdLocks` checks (a link thread asking for T, C or V throws), and link callbacks only hand
work to link threads (4b). A violation thrown part-way through an acquisition leaves the record empty, so the next
command on the same worker starts clean.
1. **T first.** T is never requested while the thread holds C, V, or any other lock (rule 5's levels).
2. **No upgrade.** A thread holding T in read mode never requests write mode (that self-deadlocks). A command
   chooses its mode before it takes T.
3. **Downgrade only.** Write → read is done by taking read while holding write, then releasing write, which
   `ReentrantReadWriteLock` grants at once to the write holder. The record allows a T-read request while holding T
   write **and** a C taken under it (5.4a's step 8): it is a non-blocking downgrade, not a T-after-C request.
4. **At most one of C and V, and at most one of either.** Never C and V together, never two Cs, never two Vs.
5. **Levels.** Locks are taken in strictly increasing level: T (1) → C or V (2) → W (3, the per-player
   volume-write lock, added in H6c.2 for finding B8) → the `RoomStates` lock (4) → a platform queue lock (5, through
   `updateReported` or `clearSettling`) → the state-store lock (6). Levels 3–6 are held briefly and never across I/O;
   levels 5 and 6 are taken one at a time by the platform. W is requested only while holding T, never twice, never on
   a link thread, and nothing takes V or C while holding it; its body takes no queue lock. Under T write it is
   `tryLock(0)`, as C and V are.
6. **Timed waits.** Every T, C and V acquisition is `tryLock(remaining, NANOSECONDS)`, where `remaining` is
   `deadline.remainingNanos()`, measured on the monotonic ticker the deadline carries (a step of the wall clock
   neither cuts nor stretches a wait; `HouseholdLocks` holds no clock); a deadline already passed becomes
   `tryLock(0, NANOSECONDS)`, which honours fairness. **Never plain `tryLock()`**, which barges. The lock deadline is the
   command's deadline (`max-run`), except that a **relative command** (one with a `staleAfter`) waits at most **5 s**
   from its start **for the locks it takes before its first device call**: a nudge that has waited 5 s behind someone
   else's sequence is as stale as one that waited in its queue (interpretation 1). Once a command has made a device
   call, later waits (the 800 retry's C(new), 5.4a's C) use the command deadline, so a long write phase can't
   strand a regroup with nothing played. A lock taken **under T write** (a C or V, which every holder takes under T,
   so it is always free then) uses `tryLock(0, NANOSECONDS)`, and failing it is an `IllegalStateException` (a bug,
   not a wait). A failed wait is `Failed(device-timeout)` with `failedStep: lock` and `reason: lock-wait`, and never
   counts towards offline.
7. **Interrupts.** An interrupted wait rethrows `InterruptedException` (the executor's signature allows it); a
   catch that doesn't rethrow restores the flag. Every lock is released in `finally`, in reverse order.
8. **Link threads take none of T, C or V.** NOTIFY processing, renewals, the probe and full reads touch only the
   `RoomStates` lock and the platform's locks. Topology listeners and `PlayerHealth` callbacks, which can fire on a
   command thread holding T, C or V (a SUBSCRIBE, a `Browse`), only enqueue to link threads (4b).
9. **Platform hooks never reach device locks.** Spec hooks are pure, `AvailabilityCheck` reads volatile flags, and
   the platform never calls an executor under a queue lock.

**Why it can't deadlock.** A deadlock needs a cycle of threads, each waiting for a lock another holds. By rule 5
every thread acquires locks in strictly increasing level, with one exception, the downgrade (rule 3), which never
blocks; nothing re-enters a lock it holds. Platform and link threads start at level 4 or above and never go back down
(rules 8 and 9). Order the locks by level, and within level 2 note that no thread holds two (rule 4). In any
wait-for cycle, each thread waits for a lock at a level strictly above every lock it holds; following the cycle, the
levels strictly increase all the way round and return to the start, which is impossible. So there is no cycle.
Independently, every wait at levels 1 and 2 is timed (rule 6), so even a bug in this argument ends in
`device-timeout` rather than a hang, and the watchdog watches the workers.

**What it costs: a correction to PLAN §3.3.** PLAN says "a writer waiting behind a long play never blocks readers
for the length of that play". With any `ReentrantReadWriteLock`, fair or not, a reader that arrives **after** a
writer has queued waits for that writer, and the writer waits for the readers already in. So a volume nudge that
arrives while a `group` waits behind a play waits for the rest of the play plus the regroup. That wait is bounded by
the in-flight sequence's call deadlines and by rule 6's 5 s for a nudge. PLAN is corrected to say so
(interpretation 1); avoiding it would mean letting nudges skip T, which would let a volume write land inside a
play's volume step.

**What each command holds, and for how long.** Calls are about 50 ms each on the LAN; every call has its own 5 s
deadline, inside the command's 30 s. A sequence stops at its first failure, so T write is held for at most the fast
calls plus one call deadline plus the verify wait; hardware check 9 measures it.

| Command | PR | T | Then | Device calls under the locks |
|---|---|---|---|---|
| play, pause, next, previous | 4c | read | C(coordinator) | 1 (+ on fault 800, one topology re-read and one retry, below) |
| `playpause` | 4c | read | C(coordinator) | `GetTransportInfo`, then `Play` or `Pause` |
| set volume | 4c | read | V(coordinator) | `SetVolume` on the room's own player |
| mute, unmute | mute | no household lock: the room's own player, one writer queue | — | `SetMute` on the room's own player (after a check that the player is still in the topology) |
| `mute/toggle` | mute | no household lock: as above | — | `GetMute`, then `SetMute` with the opposite, on the room's own player |
| volume up, down | 4c | read | V(coordinator) | `GetVolume`, then `SetVolume` (or none) |
| `group-volume` | 4c | read | V(coordinator), after `supersedeQueued` per member | `SetVolume` on each member, in key order |
| group, ungroup, `group/toggle` | 4d | write | — | `GetZoneGroupState`, at most one join or leave, `GetZoneGroupState` (+ one verifying re-read) |
| favourite or stream, no `members`, no `volume` | 4d | read | C(coordinator) | favourite: `Browse`, then direct (`SetAVTransportURI`, `Play`) or queued (`AddURIToQueue`, `SetAVTransportURI`, `Seek`, `Play`); stream: `SetAVTransportURI`, `Play` |
| favourite or stream with `members` or `volume` | 4d | write, then downgraded to read | C(new coordinator), taken under T write just before the downgrade | write part: `GetZoneGroupState`, one `SetVolume` per target room, the leaves and joins, `GetZoneGroupState`; read part: as the row above |

The coordinator is resolved **at run time** from the topology cache while T is held (PLAN §3.3), never at enqueue.
That resolution re-checks the room: a player missing from the topology under T is `unknown-resource`, even though
the catalogue check before the lock passed.

**The coordinator changed underneath.** T, C and V order **only our own writers**; someone in the Sonos app can
regroup at any time. **Any** `Refused` at a transport or play step (800 is the documented one, but a member that
just lost its coordinator role may answer 701) is followed, still under T read, by one direct topology re-read
(4b: never coalesced). If the room's coordinator changed, the command releases C(old), takes C(new) (rule 4 holds:
one C at a time; its wait uses the command deadline, rule 6) and retries **once**. Otherwise the refusal is mapped
as below. Check 12 records which codes each action really returns.

**Group volume supersedes members' queued volume.** `group-volume` (and 5.4a's volume step) writes other rooms'
volume, so a `set-volume` already queued on a member would land later and win with older intent. Before taking V,
the command calls `supersedeQueued(member, volume, thisCommandId)` for each member, as hue's all-off does for its
rooms (a deliberate decision in `AGENTS.md`). `supersedeQueued` also names the member's **running** `set-volume`
(`runningBefore`), which a worker took from its queue but which may not yet hold V; it could take V after the group's
writes and overwrite a member with older intent. So the command waits for each such command to be final (a bounded
wait of 10 s in total, never past the command's lock deadline, then a warning and on it goes, as all-off does) before
it takes V. **That wait holds no lock.** The older command needs T for reading, and T is fair: with a writer queued,
it would wait behind the writer, while a read hold kept by the waiting group would keep the writer waiting for us
(a stall of the full 10 s, and the older write landing after ours anyway). So the order is: resolve the group from the
topology cache with no lock (a missing room or a group with no coordinator ends the command here), sweep and wait,
then take T for reading and re-validate. If the room's coordinator or members changed while it waited (someone
regrouped in the Sonos app), nothing is written and the command fails 409 `conflict` with `reason: group-changed`,
which the caller may retry; a room that left the topology is `unknown-resource`. T, C and V order only our own
writers, so the command does not chase a group someone else changes. The members written are the topology's: a visible member with no catalogue key is written too, under the
global cap, and logged by its hashed id. A group whose coordinator's address was rejected ends the command before
anything is swept, as 503 `device-offline` with `reason: no-coordinator` (nothing can be sent to the group); every 4c
runner answers it that way. Same row as "no topology yet".

### Command specs (PLAN §3.3, §5.1)

`SonosSpec` is sealed. All hooks are pure; anything they need (the room's key, the default coordinator's key, a
clamped value) is fixed at enqueue.

| Command | PR | Family | `dependsOn` | Reads at run time | Stale after | `covers` | Combines |
|---|---|---|---|---|---|---|---|
| `play` | 4c | — | `grouping` | no | 5 s | — | no |
| `pause` | 4c | — | `grouping` | no | 30 s (ADR-0039; was 5 s) | — | no |
| `playpause` | 4c | — | `grouping` | yes (the device) | 5 s | — | never (pairs never cancel) |
| `next`, `previous` | 4c | — | `grouping` | no | 5 s | — | no |
| `volume-up`, `volume-down` | 4c | — | `volume` | no | 5 s | — | an adjacent step **in the same direction** merges: steps add |
| `set-volume` | 4c | `volume` | — | no | never | earlier `set-volume` | no |
| `group-volume` | 4c | — | `grouping` | no | never | — | no |
| `mute`, `unmute` | mute | `mute` | — | no | never | every earlier `mute`, `unmute` and `mute-toggle` | no |
| `mute-toggle` | mute | `mute` | `mute` | yes (the device: `GetMute`) | 5 s | nothing | never (a stale first press plus a second press made because nothing happened must flip once) |
| `group` | 4d | `grouping` | — | no | never | every earlier `grouping` command | no |
| `ungroup` | 4d | `grouping` | — | no | never | every earlier `grouping` command | no |
| `group-toggle` | 4d | `grouping` | `grouping` | yes (the fresh read under T write) | never | nothing | never |
| `favourite` | 4d | — | `grouping`, plus `volume` when `volume` is given | no | 5 s | — | no |
| `stream` | 4d | — | as `favourite` | no | 5 s | — | no |

- **`desired`**: `set-volume` → `{"volume": min(value, cap)}`; `mute` → `{"muted": true}`, `unmute` →
  `{"muted": false}`, `mute-toggle(before)` → the opposite of `before.muted`, null if `before` is null (the run-time
  read then decides); `group(to=X)` → `{"coordinator": null, "members":
  [self, X]}`; `ungroup` → `{"coordinator": self, "members": [self]}`; `group-toggle(before)` → the ungroup value if
  `before.members` has more than one entry and contains the default coordinator's key, else the group value with
  `X` = default; null if `before` is null (the executor then decides from its fresh read). The others have no
  family and return `before`.
- **Mute takes no household lock** (decided with mute, 2026-12-11). It acts only on the room's own player and the
  room's queue is the only writer of a room's mute, one command at a time and in order, so there is nothing to
  order against: no T, V, W or C, so it never waits behind a `members` play's T write, and no applied ledger or
  stale-by-newer check. The runner checks only that the room's player is still in `transport.topology()`; a player
  that has left it ends `unknown-resource`, as for any other runner. A UPnP fault is `failed` with `failedStep:
  set-mute` (or `get-mute` for the toggle's read); a fixed line-out player is not pre-checked, the speaker decides
  (hardware check, below).
- **Settling is cleared per family** (platform `clearSettling(resource, families)`): `group-volume`, a play's failed
  volume step and a regroup give up the settling of `volume` and `grouping` on the rooms they touch, never a
  settling `mute`, which only the speaker's own report, 3 s, or a later dependent command ends.
- **Up and down never cancel.** An up and a down aren't an exact inverse once a cap or 0 clips either, so they don't
  combine (PLAN §3.3 allows `CancelOut` only for exact involutions).
- **`playpause`** reads the device, not `desired` (PLAN §3.3): under C, `GetTransportInfo` on the coordinator;
  `PLAYING` and `TRANSITIONING` → `Pause`, anything else → `Play`. `NO_MEDIA` then fails `Play` with 701, which is a
  `conflict`.

### The executor and the 4c commands

- **At run time**, before taking any lock: the room must still be in the catalogue and not `gone`, else
  `unknown-resource`. Each call's deadline is the earlier of its own 5 s and the command's deadline.
- **Transport** (play, pause, next, previous, `playpause`): T read → resolve the coordinator → C → call(s) →
  release.
- **Set volume**: if the room's reported `fixedVolume` is true, `conflict` with `reason: fixed-volume` and no call.
  Else T read → V(coordinator) → `SetVolume(min(value, cap))` on the room's own player. A clamp is logged at INFO
  (room key, requested, cap). `Succeeded(applied = {"volume": clamped})`.
- **Volume up and down**, like set, first answer `conflict` (`fixed-volume`) for a room whose reported
  `fixedVolume` is true. They use `GetVolume` then `SetVolume`, not `SetRelativeVolume`** (interpretation 3), under V:
  `new = clamp(current ± steps × volume-step, 0, cap)`. A relative call can't be capped without first going above
  the cap, and a speaker already above its cap (set from the Sonos app) must not be raised. If `new` equals
  `current`, or `up` finds `current ≥ cap`, nothing is sent and the outcome is `Succeeded(noop)`. `up` never lowers a
  volume that is already above the cap.
- **`group-volume`** (PLAN §5.1): T read → the room's current group from the cache → `supersedeQueued` on each
  member → V(coordinator) → for each
  member in key order, skip a `fixedVolume` member (logged), else `SetVolume(min(value, cap(member)))`. A failed
  member doesn't stop the rest; the outcome is the **first** failure with `failedStep: volume/<room>`, else
  `Succeeded`. If every member is fixed, `conflict` with `reason: fixed-volume`. Afterwards `clearSettling` on every
  member and `refresh(player, RENDERING)` for each, so their state is re-read (PLAN §5.1). `clearSettling` clears
  the `volume` and `grouping` settling on those rooms (not `mute`); accepted, since the re-read follows at once.
- **After a call**, the executor doesn't predict state: events, the requested refresh or settling show the result.

### Failure mapping

`DeviceOutcomes` turns a `CallResult` into a platform outcome. Problems carry `failedStep`, and for favourites
`room` and `favourite` (PLAN §5.5); extensions are strings.

| Result | Problem | `reason` | Counts towards offline |
|---|---|---|---|
| `Refused(NOT_AVAILABLE_NOW)` (701, 711, 712, 715): next on radio, pause with nothing playing | `conflict` (409) | `not-available` | no |
| `Refused(UNPLAYABLE)` (714, 716, 737–739) | `conflict` | `unplayable` (the detail says a music service may need signing in again, or the stream's format isn't supported) | no |
| `Refused(NOT_COORDINATOR_OR_UNPLAYABLE)` (800); every refusal at a transport or play step is mapped only after the coordinator re-read finds no change | `conflict` | `unplayable` at `set-uri` and `add-to-queue`, else `not-available` | no |
| `Refused(INVALID_ARGS)` (402) | `device-error` (502) | — | no |
| `Refused(OTHER)` | `device-error` | — (detail: `UPnP fault <code>`) | no |
| fixed volume (pre-check, or a `FIXED_VOLUME` refusal) | `conflict` | `fixed-volume` | no |
| `ApiDisabled` | `api-disabled` (503) | — | marks `apiDisabled` |
| `BadAnswer` | `device-error` | `connection-reset` when that was the cause | no |
| `Unreachable` | `device-offline` (503) | — | yes (hard failure) |
| `TimedOut` | `device-timeout` (504) | — | no; it asks for a check |
| lock wait passed | `device-timeout` | `lock-wait` | never |
| room, member or `to` gone at run time | `unknown-resource` (404) | — | no |
| favourite gone at play time (4d) | `unknown-resource` | — | no; refreshes the cache |
| favourite with no playable URI (4d) | `conflict` | `no-playable-uri` | no |

### Enqueue: commands and controllers

`SonosCommands` (in `command`) does, for every command endpoint, in this order:
1. no topology yet (the household isn't ready) → 503 `device-offline`; the household's API disabled → 503
   `api-disabled`;
2. the room key through the current catalogue: unknown or `gone` → 404 `unknown-resource`;
3. the body (`command.Validation`): 400 `invalid-request`, and 409 `conflict` for a self-join (below);
4. availability: the room's own player offline → 503 `device-offline` (also the platform's `AvailabilityCheck`, which
   reads only volatile flags); for coordinator commands (transport, play) the room's **coordinator** offline → 503;
   for a play with `members`, any member offline → 503; the room's player API disabled → 503 `api-disabled`;
5. `queues.enqueue(room, spec, clientId)` (which may answer 429), then `CommandResponses.respond`, so
   `Prefer: wait` works.

Validation rules (4c's share; 4d adds its own):
- `PUT …/volume` and `PUT …/group-volume`: `{"volume": n}`, `n` a JSON **integer** 0–100 (`"50"`, `50.5` and a
  missing value are 400);
- bodies are optional where every field is (Companion sends none, PLAN §3.1); unknown fields are ignored.

Endpoints in 4c: `POST /v1/rooms/{room}/play|pause|playpause|next|previous`, `POST …/volume/up|down`,
`PUT …/volume`, `PUT …/group-volume`, `GET /v1/rooms/{room}` (404 for an unknown or gone key; the state otherwise),
`GET /v1/catalogue`. The starter provides `/v1/state`, `/v1/events` and `/v1/commands`.

### Configuration (PLAN §4)

`SonosProperties` (`@ConfigurationProperties("sonos")`, validated through `room.SonosSettings`):

| Key | Rule (startup fails otherwise) |
|---|---|
| `server-port`, `event-port`, `ssdp-port` | 1–65535 |
| `advertise-ip` | blank or an IPv4 literal |
| `seed-ips` | IPv4 literals |
| `household` | blank or a 16-hex hashed id |
| `volume-step` | 1–20 |
| `max-volume` | 0–100, default 60 |
| `max-volume-per-room` | key → 0–100; **replaces** `max-volume` for that room (interpretation 7); a key that matches no room is listed in `unresolved`, not a startup failure |
| `default-coordinator` | a valid `ResourceKey`; resolved lazily, listed in `unresolved` if it matches no room |
| `favourites-refresh` | a duration, 1 minute to 1 day, default 10 minutes |
| `pins.rooms`, `pins.favourites` | as hue's pins |

`application.yaml` sets `server.port: ${sonos.server-port}`, the non-optional `file:` import of
`/config/config.yaml`, and `springdoc.api-docs.enabled=false`. A release may only add optional keys. The old
`sonos.rooms` and `sonos.favourites` name maps are gone (PLAN §4 is rewritten).

### Lifecycle

Shutdown, in order (as PLAN §3.3, and as hue's `ShutdownOrderTest` checks):
1. the link stops scheduling: discovery, the probe, reconciliation, renewals, the favourites poll;
2. the platform stops accepting commands and drains the queues;
3. every SID is unsubscribed, 2 s in total;
4. the NOTIFY listener stops; lanes are discarded.

`ShutdownOrderTest` (H2a) checks steps 1 to 4 in one context: a spy on the link notes, at each of its three shutdown
calls, whether a command enqueued at that moment is still accepted. `RoomStates.refresh` publishes every room's
state before it makes the new catalogue visible, so a reader that finds a room in the catalogue finds its state.

### OpenAPI

As hue's (STEP-3): springdoc in test scope, `sonos-service/openapi.json` committed, the drift test (tagged
`spring`) with the regeneration command
`./mvnw -pl sonos-service -am test -Dtest=OpenApiDocumentTest -Dsurefire.failIfNoSpecifiedTests=false -Dhome.openapi.write=true`.
The `openapi-diff` step already loops over `*/openapi.json` and passes when the base has no file.

### 4c tests

- **Keys, ids and pins**: derivation, collisions, pins (match, unmatched, duplicate id, duplicate key, invalid key,
  invalid id, pin beats derived), the three id prefixes with fixed vectors.
- **Renames and gone**: a rename emits `catalogue-changed`; a vanished room reports `gone`, gets 404, and comes back,
  with no second `register`; a `sleeping` one reports `online: false` without `gone` and gets 503; a new room is
  registered before the catalogue names it.
- **Catalogue**: from fixtures through `FakeSonos`; favourite types and `playable`; effective caps; households;
  `GET /v1/catalogue` causes no device call (`FakeSonos` counts).
- **Favourites cache**: a ContentDirectory change adds a favourite; the poll does when no event arrives; a missed
  alias schedules exactly one refresh; a burst of changes causes at most two browses (PLAN §5.5's tests).
- **State**: each field from its source; members from the coordinator; `favourite` and `streamTitle` matching
  without any URI in the output; the same NOTIFY twice and the 10 s radio churn emit one event; an older topology
  doesn't overwrite a newer one; `household/home` every field.
- **Projection**: `settledBy` for both families, including the subset rule.
- **Specs**, with the platform's planner: each row of the table; same-direction merge; up and down not combining;
  `set-volume` superseding; `group-volume` and transport depending on `grouping`.
- **Executor** against `FakeSonos`: each command's exact calls; clamping with a per-room cap; up at the cap and above
  it (noop, never lowered); down at 0; fixed volume; `group-volume` skipping fixed members, continuing after a
  failure, every member fixed, settling cleared and refreshes requested; `playpause` for each transport state; the
  re-read and single retry after 800 and after 701 when the coordinator changed, and both without a change; a room
  that passed the catalogue check but is missing under T → `unknown-resource`; every row of the failure table.
- **The lock layer** (`HouseholdLocksTest`): every rule-violation case throws (T while holding C or V, write while
  holding read, C while holding V, V while holding C, a second C, a second V, T, C or V on a marked link thread, the
  `RoomStates` lock before T); the downgrade with and without a C held under T write; a passed deadline tries once
  with `tryLock(0, NANOSECONDS)` and gets a free lock but not a held one; a C or V under T write that isn't free
  throws; a lock held by another thread (released through a latch) is then acquired; an interrupted waiter rethrows
  and holds nothing afterwards; a violation part-way through an acquisition leaves the record empty and the next
  command on the same worker passes.
- **Lock discipline** (`LockDisciplineTest`, `FakeSonos` holding calls on latches; the call log asserts order):
  1. two `group-volume` commands on rooms A and B of one group, the first held inside its sequence: the second
     waits; every room ends at the later value; each sequence's `SetVolume` calls are contiguous in the log (PLAN
     §3.3's test);
  2. a room-local set during a `group-volume` lands before or after the whole sequence, never inside it (PLAN §3.3's
     test);
  3. two transport commands from two rooms of one group: the second waits for the first's C;
  4. a volume nudge completes while a transport command holds C (V and C are independent);
  5. a relative command whose 5 s has passed on the manual clock while it is parked for V fails `lock-wait`, while
     a `set-volume` in the same position keeps waiting up to its command deadline;
  6. a seeded random stress of 2,000 commands over four rooms in two groups ends with no rule violation and **a
     final outcome for every command** (some may time out; invariants only, not coverage);
  7. `group-volume` with a member's `set-volume` held at the head of its queue (on a latch) and an older one queued
     behind it: the queued one is superseded and never runs;
  8. an 800 retry whose C(new) wait starts more than 5 s after a relative command began still waits on the command
     deadline and plays.
- **Monotonic deadlines (H3 follow-up C1).** Every call, command and lock deadline in the command path is a
  `Deadline` on the platform's ticker bean (`ExecutionContext.runDeadline()` and `atMost`; `Deadline.after(ticker,
  timeout)` for the link's own reads and probes, through `LinkClocks(clock, ticker)`), so a step of the wall clock
  (NTP, a VM resume) cannot time a command out, hang a lock wait or lengthen a retry. `HouseholdLocks`, `ModelReader`
  and `FavouritesCache` hold no clock. The wall clock stays only for what is a time of day (certificate validity,
  snapshot times) and for the wall-clock half of a subscription lease (below).
  The step tests (`HouseholdLocksWallClockStepTest`, `RunDeadlinesStepTest`, `TopologyVerifyStepTest`,
  `SpeakerClientRetryDeadlineTest`, `ExecutorWallClockStepTest`) couple a `ManualTicker` to the `ManualClock`
  (`advance` moves both, `jumpTo` only the wall clock), step the wall clock by plus and minus an hour, and read each
  boundary one nanosecond before and exactly at it.
- **Monotonic link timers (H3 follow-up C2).** The rest of the link is on the ticker too, through `LinkClocks`:
  - **GENA leases are the one place both clocks count** (ADR-0025). `System.nanoTime` is `CLOCK_MONOTONIC` on Linux and
    stops while the host is suspended, but the speaker counts its 1800 s lease in real time. A `Lease` (kept in
    `Active`, `Renewing` and each lapsing SID) holds the lease's end as a `Deadline` on the ticker and as a wall-clock
    `Instant`, and has **ended when either has passed**. A wall-clock step forwards, or a suspend, costs an early,
    harmless resubscribe at the next sweep; a step backwards cannot keep a lapsed lease alive, because the ticker has
    passed it. The lapsing list and the shutdown targets use the same rule. Renewal and retry timers are scheduler
    timers on the ticker (they fire late after a suspend; a late renewal meets a 412 and resubscribes).
  - **The lease starts when the request is sent.** The speaker counts from its answer, so `Lease.Start` reads the ticker
    and the wall clock just before each SUBSCRIBE or renewal and the lease is built from those readings (`Sent` carries
    them with the answer), not from the moment the response is processed. A lease that has ended on either clock is
    also left out wherever a SID is chosen for UNSUBSCRIBE: the lapsing SIDs a granted SUBSCRIBE releases, the SIDs of a
    dropped entry, and the shutdown targets. A forward wall step or a suspend therefore never causes an UNSUBSCRIBE
    for a lease that has already ended.
  - **Recovery after an ended lease is at the next link tick** (`probePeriod`, which runs the sweep), not at once.
    After a forward wall step the speaker still holds the old SID until its real lease ends: it is neither
    unsubscribed nor kept as lapsing, and its NOTIFYs to the forgotten token are refused. Every other window here
    (liveness, the exhaustion window, the resync window, backoffs) stands still across a suspend, as the ticker does.
  - **The SUBSCRIBE backoff** (`retryAt`) is a `Deadline`: a step forwards neither releases a backoff early nor does a
    step backwards hold it. **The shutdown budget** is a `Deadline` set when the book is closed; an UNSUBSCRIBE after
    that gets what is left of it and none once it is gone.
  - **The resync throttle** keeps the end of its window as a `Deadline`, so a step backwards cannot defer a
    resynchronisation by the size of the step. **Link liveness** and the **NOTIFY exhaustion window** are deadlines on
    the ticker, so a step forwards cannot fail the check (and halt the process through the watchdog) and a step
    backwards cannot hide a stuck scheduler or listener. The exhaustion start stays "unset" as a null reference, never
    a tick of 0 (a ticker may read anything).
  - **SSDP** measures the 3.5 s window and the 500 ms resends on the ticker, as offsets from the first send, and
    `SsdpChannel.receive(Deadline)` takes the deadline itself. The production channel rounds the time left **up** to
    whole milliseconds (`Math.ceilDiv`), caps it at 10 s, returns empty only when the deadline has passed, and never
    sets a socket timeout of 0 (which waits for ever); so a remainder under a millisecond is waited for, not spun on.
  - The step tests (`SubscriptionExpiryStepTest`, `ResyncThrottleStepTest`, `LinkLivenessStepTest`,
    `NotifyListenerExhaustionStepTest`, `SsdpSearchWindowStepTest`, `UnsubscriberBudgetStepTest`, and the rounding
    tests in `MulticastSsdpChannelTest`) couple a `ManualTicker` to the `ManualClock` and step the wall clock by an hour
    either way; the suspend case is a wall-clock step with the ticker standing still. Each boundary is read one
    nanosecond before and exactly at it.
- **How lock tests wait.** Lock waits park on real time (`ReentrantReadWriteLock` has no injectable clock, and its
  read lock has no `Condition`), so tests never sleep and never advance a clock to end a wait. `HouseholdLocks`
  exposes `hasQueuedThread` and `getQueueLength` for T, C and V; a test waits, with `TestPatience`, until the thread
  under test is parked, then acts. "Timed out while parked" uses a small real limit (1–50 ms) against a lock held on
  a latch. There is no `Waiter` seam for locks.
- **Enqueue** (`SonosCommandsTest`): the order of checks; each 400; 404 for gone; 503 for room, coordinator and
  `api-disabled`.
- **MockMvc** (tagged `spring`): every 4c endpoint's 202, 400, 404 and 503, `Prefer: wait`, and `GET /v1/rooms/{room}`.
- **The whole application** starts against `FakeSpeaker`s (seeded by address, ports injected), subscribes, receives
  a NOTIFY and shows it in `/v1/state`; shutdown order.
- **ArchUnit**: the rules above, now non-empty.

## 4d: topology and play

### Decided in the build (4d)

- **`FavouriteRouting` is in `device`, not `upnp`.** The catalogue's `playable` (built in `room`) has to agree with
  the route, and neither `room` nor `command` may see `upnp`. `Favourite.playable()` is now route-based: a bare or
  unknown scheme is not playable. `Favourite` gained `metadataItemId` (the id of the item inside `r:resMD`), set by
  `BrowseParser`, with a six-argument constructor kept for callers that have none.
- **Compound plays live on the seam.** `DeviceCalls.playFavourite` and `playStream` do their browse, route and calls
  inside `upnp` (`FavouritePlays`), so the executor holds C for the whole sequence and the `command` package never
  sees a URI or a DIDL document. A favourite is found by `FavouriteIds.of(item id)`, so a rename does not matter.
- **Verify polls** are offsets from the join: 250, 500 and 1000 ms, then 2000, 3000 and so on, each only if it is
  within the verify cap (default 2 s, a constructor parameter through `SonosExecutor.Timing`) and before the
  command deadline. A room that never settles takes six reads in all at the default cap. The offsets are measured
  from a reading of the ticker taken just before the first verifying read, each pause waits for the time that is left
  to its poll on that ticker, and a poll that falls exactly on the command deadline is not made.
- **With `members` absent no regroup is verified**: the write phase publishes the topology it read first and plays
  on that group's coordinator.
- **A fixed-volume room is skipped** in a play's volume step (logged at INFO by key), as `group-volume` does.
- **A play that names `members` skips the coordinator-offline check at enqueue**, because its write phase decides
  who the coordinator is. The room itself, and every member, still must be online.
- **`invalidMembers`** lists the valid-format keys that are not rooms, sorted; a key that is not even a valid key
  appears as `<invalid>`, so a request body is never echoed.
- **The alias and the room are resolved before the body** (404 before 400), and an unknown alias asks the favourites
  cache for one coalesced read.
- **A favourite with `playable: false` is still enqueued**; it fails when it runs with `no-playable-uri`, naming
  `room` and `favourite`, and nothing is sent.
- **A failed regroup call is not followed by a topology publish**: the speakers' own events cover it.
- **`GONE`** (the favourite is no longer listed when the play browses) fails `unknown-resource` with `failedStep:
  browse` and asks the favourites cache for a refresh.
- **Refusal mapping** at the new steps: 800 at `set-uri` or `add-to-queue` is `unplayable`; 800 anywhere else is
  `not-available`. A play's problems carry `room`, and `favourite` for a favourite
  (a stream's carry the room only), on every failure path, including the write phase.
- **`SonosExecutor`** takes the favourites refresh as a `Runnable` and a `Waiter`, with a `Timing` record for tests.
  `SonosCommands` takes the same `Runnable`.
- **A stream URL is printable ASCII** (0x21 to 0x7E) with a port from 1 to 65535 if it has one; anything else is a
  400 at enqueue, so a caller must percent-encode an IRI. Bidi, zero-width, control and non-ASCII characters never
  reach DIDL or SOAP.
- **A room's track text never shows a stream address**: a title, artist or album that contains the URI this service
  played (or its part after `://`), or that looks like a URL with a scheme, is dropped from state and events.
- **Each device call of a compound play has its own deadline**, `min(now + 5 s, command deadline)` on the ticker
  (`runDeadline().atMost(5 s)`), worked out just before the call (`Deadlines`): each browse page, `AddURIToQueue`, `SetAVTransportURI`, `Seek` and `Play`.
- **The volume step of a play** supersedes a room's queued set-volume commands just before that room's own write, so
  a room the sequence never reaches keeps them. It stops at the first failed write (nothing is rolled back); the
  rooms already written have their settling cleared and their volume read again on every ending, success or failure.
- **An absent `to` with a default coordinator that is not a room** is 400 `no-default-coordinator`; a named `to` that
  is not a room is `unknown-target`.
- **Stream titles** lose characters XML 1.0 cannot carry (lone surrogates, U+FFFE and U+FFFF) after `DeviceText`
  cleans them, then are cut and stripped; a title that ends up blank is a 400.
- **A play that writes first runs inside one `writeThenRead`**: the regroup and volume writes under T write, then
  the play under T read and C with no writer let in between. If the write phase fails, the write part names the
  room's own player (its C is always free under T write) and the read part returns without playing. The one
  refusal retry of such a play, when the coordinator moved, runs after that call in a fresh `underTopologyRead`
  bounded by the command deadline, so a writer may run between the first attempt and the retry; that is accepted,
  because the retry re-resolves the coordinator anyway. A play that writes nothing retries inside its own T read.
- **A play with a volume waits for older set-volumes first, then re-checks its group.** Before it takes T write, and
  holding no lock, the play finds the older set-volume command a worker already took on each room it will write
  (`CommandQueues.runningBefore`, a read-only look that removes nothing) and waits for them, as group volume does:
  at most 10 s and never past the command deadline. Queued commands are still superseded per room just before that
  room's own write, so a room the sequence never reaches keeps them. With `members` absent the wait covers the
  group the cached topology showed; under T write the fresh read must show the same members, or the play is a 409
  `group-changed` and writes nothing. Every member of the group is a target, whether or not it has a catalogue
  key: one with no key is written under the global cap and named by its hashed id only.
- **An older volume command never overwrites a newer one's write (`dropped_stale`).** The wait cannot cover a
  command a worker dequeues after it (one queued behind the older running command, say, which is taken the moment
  that finishes), and such a command would otherwise land after the play's volume and undo it. So platform-core
  keeps, per resource and family, the acceptance sequence of the newest command that applied
  (`CommandQueues.recordApplied`, `newerApplied`; `Outcome.DroppedStale` may now be returned by an executor). The play's
  volume write, a group volume's member write and a set-volume or step write each record themselves on the room.
  A set-volume or step that holds its locks and finds a newer command already recorded ends `dropped_stale` without
  writing (409 `stale`); a group volume skips such a member (and is `dropped_stale` if every member was skipped), and
  a play skips the volume step of such a room and plays on. A command accepted after the play is never swept or
  dropped by it: it applies normally and has the last word. A command that is unknown to the queues (a test running
  an executor directly) is never found stale.
- **A play records what it played while it still holds C**, in `sequence()`, on every path (read-only, the read part
  of `writeThenRead`, and the refusal retry). Two plays that share a coordinator therefore leave their markers in
  the order of their device calls; recorded after C was released, the earlier play could be descheduled and overwrite
  the later one's marker.
- **A group with no usable coordinator is offline, not missing.** Every play path, and a join whose target room's group
  has none, keeps the group and asks `DeviceOutcomes.unusable`: 503 `device-offline` with reason `no-coordinator`. Only
  a room that is not in the topology at all is 404.

### Grouping (PLAN §5.4)

- **Validation** (enqueue):
  - `group` `{"to"?: key}`: `to` absent → `default-coordinator`. `to` equal to the room → **409 `conflict`**
    (self-join, the request alone shows it). `to` unknown or gone → 400 with `reason: unknown-target`. Absent `to`
    with an unresolved default → 400 with `reason: no-default-coordinator`;
  - `group/toggle` on the default coordinator's own room → 409 (it would be a self-join); an unresolved default →
    400 as above;
  - `ungroup`: no body.
- **`group(to=X)`**, under T write:
  1. `readTopology` (fresh, not the cache: a direct request to the room's own player, never coalesced, 4b);
  2. X's coordinator Y (X gone now → `unknown-resource`, `failedStep: to`);
  3. the room already in Y's group (including the room being Y) → no call, `Succeeded(noop, applied)`;
  4. else `join(room, Y)` (`SetAVTransportURI x-rincon:<Y>` to the room's player);
  5. `readTopology` again (the same player); if the room isn't in Y's group yet, poll it at 250, 500 and 1000 ms
     after the join (through `Waiter`, still under T write), up to a cap (a constructor parameter, default 2 s) and
     never past the command deadline, then `conflict` with `reason: regroup-mismatch` if it still isn't. Check 19
     measures the real settle time for one, two and three rooms;
  6. `RoomStates.applyTopology` with that read, so `updateReported` runs for every affected room before success
     (PLAN §5.4a "Result");
  7. `Succeeded(applied = the room's grouping from the read)`, which reports the coordinator it really joined.
- **`ungroup`**: the same shape with `leave(room)` (`BecomeCoordinatorOfStandaloneGroup`); a room already alone is
  a noop. If the room was the coordinator, Sonos hands playback to another member and the leaver goes quiet
  (PLAN §5.4).
- **`group/toggle`** always decides from its **fresh read under T write**, not from `before`: on Sonos, T write can
  wait up to `max-run` behind other topology commands, so AGENTS' "`before` is frozen about 1 s earlier" holds only
  for Hue (a deliberate decision in `AGENTS.md`). The spec's `desired` still projects from `before` for settling.
  Then it runs as `ungroup` or `group(to=default)`.
- **Grouping never settles.** Grouping commands apply their result synchronously (step 6 publishes the re-read
  before success), so 4d adds **`CommandSpec.settlesOnApply()`** to platform-core (default false); when it is true,
  `DesiredTracker.succeeded` sets no settling for the family. `group`, `ungroup` and `group-toggle` return true.
  Without it, a settling window set after the locks are released could be undone by a regroup and `clearSettling`
  from another room in between, leaving stale settling for 3 s and a toggle going the wrong way. Hue's specs keep the
  default, so hue is unchanged.

### Playing on a set of rooms (PLAN §5.4a)

- **Validation** (enqueue, both `favourite` and `stream`):
  - `members`: absent or `null` keeps the current grouping; otherwise an array of at most 32 strings;
  - the room itself or a duplicate in `members` → 400 `invalid-request`;
  - unknown or gone members → 400 with **`invalidMembers`: the unknown keys, sorted, comma-separated** (problem
    extensions are strings: interpretation 12);
  - an offline member → 503 `device-offline`;
  - `volume`: a JSON integer 0–100.
- **The sequence**, one command on the room R:
  1. if neither `members` nor `volume` is given: T read → coordinator from the cache → C → play (below) → done;
  2. otherwise **T write**, then `readTopology` (fresh);
  3. the target set G: `{R} ∪ members` when `members` is given, else R's current group;
  4. if `volume` is given: `supersedeQueued(room, volume, thisCommandId)` for each room of G (as `group-volume`,
     4c), then `setVolume(room, min(volume, cap(room)))` for each, in key order, while each is still where it is
     (O12) (`failedStep: volume/<room>`). No V is taken: T write already excludes every volume writer (PLAN §3.3);
  5. if `members` is given, regroup so that R's group is exactly G **with R as coordinator**: first, if R isn't a
     coordinator, `leave(R)`; then `leave(m)` for each member of R's group not in G; then `join(m, R)` for each room
     of G not yet in R's group, all in key order (`failedStep: group/<room>`). A listed room that was another group's
     coordinator leaves that group as in PLAN §5.4;
  6. `readTopology` again, and verify (as `group` step 5, `failedStep: regroup`);
  7. `RoomStates.applyTopology`, and `clearSettling` on every room whose group or volume changed (PLAN §5.4a);
  8. take C(R if `members` was given, else R's coordinator from the read) **while still holding T write** (always
     free then, since every C holder holds T: `tryLock(0, NANOSECONDS)`, rule 6), then **downgrade** T to read
     (rule 3). Taking C first means no reader can reach C(R) between the regroup and the play;
  9. play (below), release C, then release T read.
- **Partial failure** is reported, not rolled back (PLAN §5.4a, AGENTS): the problem's `failedStep` says how far it
  got.
- **Order evidence**: the call log in tests shows every `SetVolume` before the first `join`, the re-read before the
  downgrade, and `SetAVTransportURI` after it.
- **4f option**: `DelegateGroupCoordinationTo` (hand R's old group to another member rather than `leave(R)`) for
  step 5, if check 7 shows the plain leave disrupts the old group.

### Favourites (PLAN §5.5)

- **Enqueue**: the alias must be in the cache's keys, else 404 `unknown-resource` and one coalesced refresh.
- **At play time** the executor (under C) browses `FV:2` fresh on the coordinator and finds the favourite **by its
  id** (the item id's hash), not by name (interpretation 8): a rename in the Sonos app then doesn't break a pinned
  alias. Gone → `unknown-resource` and a cache refresh.
- **`FavouriteRouting`** (`upnp`, pure) decides from the favourite's `r:type` and the `res` URI's scheme, always on
  the coordinator. Schemes match **exactly** (the whole prefix up to and including the colon), from explicit lists:
  - **`r:type` `shortcut`** → never playable: `conflict`, `reason: no-playable-uri` (`playable: false` in the
    catalogue);
  - **direct**: `x-sonosapi-stream:`, `x-sonosapi-radio:`, `x-sonosapi-hls:`, `x-rincon-mp3radio:`, `aac:`,
    `hls-radio:`, `x-rincon-stream:`, `x-sonos-htastream:` → `SetAVTransportURI(uri, resMD)`, `Play`;
  - **through the queue**: `x-rincon-cpcontainer:`, `x-rincon-playlist:`, `file:///jffs/settings/savedqueues.rsq#N`,
    `x-sonosapi-hls-static:`, `x-sonosprog-http:`, and single tracks (`x-sonos-http:`, `x-sonos-spotify:`,
    `x-file-cifs:`) → `AddURIToQueue(uri, resMD, DesiredFirstTrackNumberEnqueued=0, EnqueueAsNext=1)` →
    `FirstTrackNumberEnqueued` N → `SetAVTransportURI(x-rincon-queue:<coordinator>#0, "")` → `Seek(TRACK_NR, N)` →
    `Play`. The queue is not wiped and `PlayMode` is not changed (**append**, owner question 4): with shuffle on,
    `Seek` may land on another track, and the queue grows with each play; both are documented in `docs/API.md` and
    checked in 4e (check 21);
  - **no `res`** (spike C3): if `r:type` is `instantPlay` and the `r:resMD` class is a container, the
    **provisional** route is through the queue with `x-rincon-cpcontainer:<resMD item id>` and the resMD as metadata
    (the form other Sonos libraries use for music-service containers); 4e (check 11) tries both this bare form and
    the `?sid=…&flags=…&sn=…` form, and 4f picks one or removes the route.
    Anything else with no `res` → `conflict` with `reason: no-playable-uri`, naming the alias. **An empty URI is
    never sent**;
  - any other scheme → `conflict`, `reason: no-playable-uri`.
- **Metadata**: the favourite's `r:resMD` string as `CurrentURIMetaData` (or `EnqueuedURIMetaData`), escaped once
  by the envelope writer (PLAN §5.5); Spotify, Apple Music and TuneIn need it.
- On success, `RoomStates.playedFavourite(coordinator, alias, uri)` so `favourite` shows in state.

### Streams (PLAN §5.6)

- **Validation** (`command.StreamUrls`, at enqueue, 400 otherwise): `{"url", "title", "members"?, "volume"?}`;
  `url` parsed strictly with `java.net.URI`: scheme `http` or `https` (any case), a host, no userinfo, at most 2048
  characters, no control characters or whitespace; `title` a non-blank string, sanitised with `DeviceText` and cut
  to 200. The service never fetches the URL (PLAN §5.6).
- **The device URI** is built by the service from the validated URL:
  - `http://host/path` → `x-rincon-mp3radio://host/path` (Sonos treats it as radio);
  - `https://…` → **kept as `https://…`**, never rewritten to `http` and never put in the plain-http mp3radio form
    (PLAN §5.6). Whether Sonos plays an https live stream as radio, and in which form, is a 4e check; 4f may switch
    to `x-rincon-mp3radio:https://…` if the hardware accepts it.
- **Formats**: v1 promises **live MP3 and AAC over http or https** only; `docs/API.md` (step 6) says so until 4e
  (check 3 also tries AAC and FLAC) shows what else plays. The service can't check the format, since it never fetches
  the URL; an unsupported one is the speaker's refusal (`unplayable`). Owner question 5.
- **Metadata**: `DidlWriter` (4a) with the title.
- **Calls**, under C: `SetAVTransportURI(uri, didl)`, `Play`. On success,
  `RoomStates.playedStream(coordinator, title, uri)`.

### AirPlay: safe by default until 4e

Nothing is known yet about what the speakers report or accept during an AirPlay session (owner's two checks, 4e).
Until then:
- `source` is `airplay` when the AVTransport URI is an `x-sonos-vli:` URI naming AirPlay, else `connect`
  (4a's table); track text is shown as reported, sanitised;
- **every command is allowed**: transport, volume, grouping and plays are sent as usual, and whatever the speaker
  answers is mapped by the failure table (a refusal is a `conflict`, never a crash or an offline mark);
- `playpause` uses whatever `GetTransportInfo` says;
- unknowns, recorded for `docs/API.md` (step 6) until 4e answers them: whether `Pause` and `Next` work, whether
  joining or leaving a group ends the AirPlay session, whether `SetVolume` is honoured or overridden by the sender,
  and what the members of an AirPlay group report.

### 4d tests

- **Grouping**: each validation case; `group` joins Y (not X) and reports Y as applied; already grouped → noop;
  `to` gone at run time; the verify poll (settled on the first read, on the 500 ms read, never → `regroup-mismatch`
  at the cap, cut short by the deadline); `ungroup` of a coordinator and of a member; alone → noop; `group/toggle`
  both ways, deciding from the fresh read when `desired` and `reported` say otherwise; every affected room's state
  updated before the outcome (the `RoomStates` record is checked when `Prefer: wait` returns).
- **`settlesOnApply`** (platform-core, `DesiredTracker` level): a spec returning true leaves no settling after
  success; a regroup and `clearSettling` from another room between the run and `succeeded` leaves none either; hue's
  specs still settle.
- **Supersession** with the platform's planner: `group`, favourite, `ungroup` all run in order and the favourite
  plays on the group's coordinator (PLAN §3.3); `group`, `group/toggle`, `ungroup` leaves only `ungroup`; a queued
  `group` and a `set-volume` both run, group first.
- **5.4a**: `members` absent, `[]`, and a list; `volume` with and without `members`; every validation case,
  `invalidMembers` sorted; the exact call order (volumes, leaves, joins, re-read, URI, play); a member that was a
  coordinator; partial failure at each step names it; settling cleared on affected rooms; a member's queued
  `set-volume` superseded by the volume step; a write phase slower than 5 s (a relative play) still takes C and
  plays (rule 6).
- **Lock discipline, the write side** (`WriteLockDisciplineTest`):
  1. a `group` waits for an in-flight play (T read) to finish; a nudge that arrives after the `group` queued waits
     for the `group` (the corrected PLAN §3.3 behaviour, pinned);
  2. a play with `volume`: no `group-volume`'s `SetVolume` lands among its `SetVolume`s (write excludes read);
  3. another room's play on the new group, parked for T read (`hasQueuedThread`) while the 5.4a command holds T
     write, gets T read at the downgrade and parks on C (the 5.4a command already holds it), then runs after the
     whole sequence: no call of it lands between the regroup and the first play's `Play`, whatever the timing;
  4. two topology commands on two rooms run in the order they reached the write lock;
  5. the stress test of 4c, now with topology commands and plays in the mix.
- **Favourites**: each route from fixtures with exact calls, one fixture row per listed scheme; a scheme that only
  starts like a listed one (`x-sonosapi-hls-static:` must not take the `x-sonosapi-hls:` route) routes by exact
  match; a `shortcut` → `no-playable-uri`; the queue path's `Seek` uses the returned track number and no
  `SetPlayMode` is sent; matching by id after a rename; gone at play time; the provisional container route only for
  `instantPlay`; no-`res` broadcast and unknown scheme → `no-playable-uri` with no empty URI ever sent (asserted on
  `FakeSpeaker`'s log); each fault in the table with `room` and `favourite`.
- **Streams**: every URL rule; http → mp3radio; https kept; the DIDL round trip; `streamTitle` in state and no
  URI anywhere in state, events, outcomes or logs.
- **AirPlay**: an AirPlay fixture shows `source: airplay`; each command against it is sent and a refusal maps to
  `conflict`.
- **MockMvc** for every 4d endpoint, and `openapi.json` regenerated.

## 4e: operations and the hardware session

> **Order changed (owner, 2026-12-10, for hardware testing on 2026-12-11):** the code side of 4e (publish matrix,
> `compose.yaml`, `deploy.sh` with the added-module rollback fix, `config.example.yaml`, `docs/SETUP.md`) was built
> ahead of 5c, in one operations PR together with 5d's (`deck-adapter`), and `docs/FIRST-DEPLOY.md` is the runbook for
> the session. The hardware checks below stay with the owner.

Not before the owner is back (Thursday 2026-12-10, evening). Everything that needs `sudo` is the owner's; Claude
runs read-only checks over Tailscale SSH. 4e follows hue's 3d (publish job, `deploy.sh`), which must have merged.

- **Publish and deploy**: the publish job, `compose.yaml` (`network_mode: host`, no secret) and
  `scripts/deploy.sh` (`HC_MODULES`, `port_for`) gain `sonos-service`, all in the same change.
- **`docs/SETUP.md`** additions:
  - ufw: 8781/tcp from the LAN and `tailscale0`; **3400/tcp from the speaker subnet only**; **1905/udp from the
    LAN** (destination port only: SSDP replies come from random source ports, spike C1);
  - the `sonos` section of `config.yaml`; reading room, favourite and household ids from `GET /v1/catalogue` to pin
    them;
  - what `eventsSilent: true` means (ufw, `advertise-ip`), and `apiDisabled` (Connection Security in the Sonos app,
    PLAN §11 Q6).
- **First deploy**, then `real-device` tests (tagged, run by hand on the box, never in CI): real multicast SSDP;
  `GetZoneGroupState`, `Browse FV:2` and LastChange parsed by our parsers, compared **privately** with the
  fixtures' structure (counts and shapes only into the repo); SUBSCRIBE and a NOTIFY through ufw on the token path;
  a scan of the logs for URIs, SIDs, tokens and RINCON ids.
- **Hardware checks.** One session the owner schedules (music will play in the rooms). Each result goes into PLAN §5
  in public-safe terms (counts, timings, behaviour; no names or ids). A result that contradicts the plan becomes a
  PLAN change and a 4f fix, never a silent code change.
  1. Joining a group that is already playing: does setting each room's volume first (O12) avoid a blip at the old
     volume?
  2. A per-member volume set just before play: does each member start at its set volume?
  3. `x-rincon-mp3radio` with https: which form (if any) plays an https live stream as radio
     (`x-rincon-mp3radio:https://…`, plain `https://…`)? Also an AAC and a FLAC live stream over http and https:
     which play, and what a refusal returns.
  4. The coordinator after `group(to=X)` when X is a member of another room's group.
  5. `GetTransportInfo` states seen across play, pause, stop, track change and stream start (`TRANSITIONING`
     included), and how long `TRANSITIONING` lasts.
  6. What a stream **drop** (the server stops), a **user pause** in the Sonos app and a **source switch** in the
     Sonos app each leave in transport state, URI and metadata, so step 9's drop check can be defined (PLAN §5.6).
  7. A coordinator leaving a group: who takes over, and what each room reports.
  8. DIDL titles with `&`, `<` and `]]>` on a real speaker (shown correctly in the Sonos app).
  9. How long T (write and read) and C are held across a play with `members` and `volume` (from the service's
     DEBUG timings), against the 30 s deadline and the 5 s nudge limit, including a run where one call fails (T
     write held for the fast calls plus one call deadline plus the verify wait).
  10. Household pinning with a second household: only if the owner has one to hand; otherwise a configured unknown
      id is checked to leave every room unresolved.
  11. **No-`res` favourites** (spike C3, PLAN §5.5): capture one Apple Music station's and one "Essentials"
      favourite's `r:resMD` **privately**, record each favourite's `r:type`, try the provisional container route in
      both the bare form and the `?sid=…&flags=…&sn=…` form (sid from the desc's service type, sn borrowed from a
      sibling favourite of the same service), and try one `shortcut`; 4f adds a scrubbed fixture and the route.
  12. Transport sent to a group **member** rather than the coordinator, and sent just after the room lost its
      coordinator role: which fault each action returns (800, 701 or other; the re-read and retry).
  13. A favourite's item id after reordering favourites in the Sonos app (is the id stable, so pins hold?).
  14. An unplugged speaker: how long until it leaves `ZoneGroupState` or appears in `VanishedDevices`, and the room
      shows `gone`; the `VanishedDevices` reasons seen, and what a portable speaker that has gone to sleep reports
      (`sleeping` → `online: false`, owner question 6).
  15. The initial NOTIFY's arrival against the SUBSCRIBE response (does it ever arrive first?), and that the
      callback's token path is used as sent.
  16. `SetVolume` on a fixed-volume output, if any device has one (the fault code for `FIXED_VOLUME`).
  17. **AirPlay, report**: during an AirPlay session from a phone to one room and to a group, what the speakers
      report: transport state, the AVTransport URI form (does `source` show `airplay`?), track metadata, and the
      topology (does the AirPlay group appear as a Sonos group?).
  18. **AirPlay, commands**: during such a session, what `pause`, `play`, `next`, set volume, `group-volume`,
      `group` and `ungroup` do: which succeed, which fault (and with which code), whether a group change ends the
      session, and whether the sender overrides a volume set by the service.
  19. **Regroup settle time**: after a join or leave, how long until the joined player's `GetZoneGroupState` shows
      it, for one, two and three rooms (sets the verify poll's cap, default 2 s); and the lag between two players'
      answers to `GetZoneGroupState` just after a regroup (why command reads go to one fixed player).
  20. **Two SUBSCRIBEs with different callback tokens** to one player and service: does the first subscription
      live on (two NOTIFY streams), or is it replaced? Does a renewal answered 412 drop it?
  21. **Queued favourite with shuffle on**: which track plays after `Seek(TRACK_NR, N)`, and what a full queue
      returns (the fault code for `AddURIToQueue`), so 4f can map it.
  22. **The largest NOTIFY** body seen (a big household's `ZoneGroupState`, a long queue), against the provisional
      256 KB cap.
  23. **AirPlay 2 to two rooms picked separately** in the sender (not a Sonos group): what each room and the
      topology report, and what `group` and `ungroup` do then.
  24. **Mute** (added with mute commands, 2026-12-11): `SetMute` on a fixed line-out player (which fault comes back;
      it maps through `UpnpFaults` today); whether `SetVolume`, or a volume change in the Sonos app, unmutes (if so,
      API.md says a volume change may unmute); whether a stereo pair or home-theatre Master mute covers the whole
      set; and that a grouped member's mute NOTIFY arrives on its own RenderingControl subscription.

## 4f: hardware follow-ups

A normal Sonnet PR, planned in a short addendum to this file once 4e's results are in: the no-`res` routes with
their scrubbed fixtures (bare or `?sid=&flags=&sn=` form, check 11), the https stream form, any fault codes that need
their own mapping (800 on a member, fixed volume, a full queue), `DelegateGroupCoordinationTo` for 5.4a if check 7
calls for it, the verify poll's cap from check 19, the NOTIFY cap from check 22, the AirPlay behaviour the owner
wants (if a command should be refused during AirPlay, that is a product decision and goes to the owner first), and
any parser change the real responses demand. It may be empty.

## Gates and delivery

- **Every gate as it stands**: Checkstyle with its metrics limits; SpotBugs with FindSecBugs; ArchUnit; JaCoCo per
  class (95% lines, 90% branches), 90% of changed lines; PIT at the parent's threshold; Sonar's quality gate on new
  code (duplication included, hence 4.0); OWASP, CodeQL and the linters. No threshold, exclusion or suppression
  changes without the owner. None is planned. The Spring packages fall under PIT's existing `*.api.*` and
  `*.config.*` exclusions only; JaCoCo's 95/90 still applies to them (testing rules above).
- **PIT shards** (`ci.yml`'s `mutation-shard` matrix and DEVELOPMENT.md's "PIT shards" table, updated in the PR
  that adds each):

  | Shard | `module` | `extra` | Added in |
  |---|---|---|---|
  | `sonos-service-upnp` | `sonos-service` | `-Dpit.targetClasses=org.gregochr.home.sonos.upnp.* -Dpit.excludedClasses.extra=org.gregochr.home.sonos.upnp.link.*` | 4a |
  | `sonos-service-rest` | `sonos-service` | `-Dpit.excludedClasses.extra=org.gregochr.home.sonos.upnp.* -Dpit.excludedClasses.extra2=org.gregochr.home.sonos.command.* -Dpit.excludedClasses.extra3=org.gregochr.home.sonos.relay.* -Dpit.excludedClasses.extra4=org.gregochr.home.sonos.device.*` | 4a |
  | `sonos-service-relay` | `sonos-service` | `-Dpit.targetClasses=org.gregochr.home.sonos.relay.*,org.gregochr.home.sonos.device.*` | PR 221 |
  | `sonos-service-link` | `sonos-service` | `-Dpit.targetClasses=org.gregochr.home.sonos.upnp.link.* -Dpit.excludedClasses.extra=org.gregochr.home.sonos.upnp.link.S* -Dpit.excludedClasses.extra2=org.gregochr.home.sonos.upnp.link.Mdns*` | 4b |
  | `sonos-service-link-s` | `sonos-service` | `-Dpit.targetClasses=org.gregochr.home.sonos.upnp.link.S*,org.gregochr.home.sonos.upnp.link.Mdns*` | PR 221 |

  Each property holds **one glob**, so nothing depends on whether a list property splits commas. Every class lands
  in exactly one shard. Each PR's description records each shard's CI time; a shard nearing **35 minutes** (of its
  45) is split before the next PR adds to it. `rest` was split that way: `sonos-service-command`
  (`-Dpit.targetClasses=org.gregochr.home.sonos.command.*`) took `command` out of it, with the second exclusion
  property `pit.excludedClasses.extra2`, which defaults to the no-such-package glob (a build change, not a gate
  change). `sonos-service-relay` later took `relay` and `device` out of it the same way, with `extra3` and `extra4`.
  `link` was split last, by time and not by package, as it is one: `sonos-service-link-s` takes the `S*` and `Mdns*`
  classes and `sonos-service-link` all the others.
- **ArchUnit**: the module rules above, from 4a.
- **Network tests** are few and thin (the listener, the SOAP client, `DeadlineExchange`, the SSDP channel): every
  rule they serve is also tested without a socket, so the `link` shard's time stays bounded.
- **Each PR** is built by Sonnet in a worktree, from this file and the PLAN sections it names, with a `changelog.d/`
  entry, the stability loops above, then one gated `./mvnw clean verify`. Before the PR opens, Opus reviews the diff
  read-only, greps it for Mockito `any(`/`anyX(` and `lenient(`, checks for `catch (InterruptedException` without a
  rethrow or `interrupt()`, and checks that no rule sits in `api` or `config`. Then CI, Codex 👍 on the exact head
  commit, and a squash-merge.

## Interpretation choices

Where PLAN was ambiguous, wrong or silent. Each is folded into PLAN (or AGENTS.md, or `config.example.yaml`) in this
PR.

1. **Readers behind a queued writer wait** (PLAN §3.3 corrected). PLAN said a waiting writer never blocks readers
   for the length of a play. A `ReentrantReadWriteLock` can't do that: readers arriving after a queued writer wait
   for it. The wait is bounded by call deadlines, and relative commands wait for locks at most 5 s, then fail
   `device-timeout` with `reason: lock-wait`. T is fair, so writers run in arrival order. Every lock wait is timed.
2. **One retry when the coordinator changed underneath** (PLAN §3.3, §5.1): any refusal at a transport or play
   step (800, or 701 from a member that just lost its role) → one direct topology re-read under T read → one retry
   on the new coordinator, else the refusal is mapped. Retry waits use the command deadline.
3. **Volume up and down are `GetVolume` + `SetVolume`** (PLAN §5.1 said `SetRelativeVolume`), so the cap is never
   exceeded even briefly, and `up` never lowers a volume already above the cap. Up and down merge only with the
   same direction.
4. **Room state fields** (PLAN §5.1): `source` is a kind (`queue`, `radio`, `stream`, `tv`, `linein`, `airplay`,
   `connect`, `other`, `none`); the alias and the stream title move to their own fields, `favourite` and
   `streamTitle`, instead of `favourite:<alias>` inside `source`; `fixedVolume` and `gone` are added; `members`
   includes the room itself. All additive or pre-publication.
5. **`group-volume`**: no family, depends on `grouping`, never stale; fixed-volume members are skipped; a failed
   member doesn't stop the rest and the first failure is reported.
6. **`grouping`'s value** is `{coordinator, members}` with subset settling; `to` unknown is 400
   (`unknown-target`), a self-join (also `group/toggle` on the default room) is 409, an unresolved default is 400
   (`no-default-coordinator`).
7. **Configuration** (PLAN §4): `sonos.rooms` and `sonos.favourites` become `sonos.pins.rooms` and
   `sonos.pins.favourites` (key → hashed id), as hue's; `sonos.household` is a hashed id; `max-volume-per-room`
   replaces `max-volume` for its room (it may be higher); `home.sonos.favourites-refresh` is
   `sonos.favourites-refresh`. `config.example.yaml`'s stale `home.rooms` registry is replaced by PLAN §4's `home`
   keys.
8. **Probe and recovery** (PLAN §5.7): the probe covers every visible player and compares state, so lost NOTIFYs
   that change transport state, volume or mute are recovered within 60 s; reconciliation every 5 minutes re-reads
   topology and every player's AVTransport and RenderingControl state, so a lost metadata- or source-only
   NOTIFY is repaired within 5 minutes; a player comes back online only on our own
   successful call, never from a NOTIFY; the anchor is sticky (the online player with the lowest hashed id when it is first chosen, and
   kept while it is online and in the household). Favourites are
   matched by id at play time, not by name (PLAN §5.5).
9. **The NOTIFY callback carries a random per-SUBSCRIBE token** (PLAN §5.8 refined): NOTIFYs are matched by token
   and SID, which also closes the race in which the initial NOTIFY arrives before the SUBSCRIBE response. Unknown
   token or SID → 412; wrong address → 403; `NT`/`NTS` missing → 400; no free permit → 503; SEQ wraps to 1.
   `eventsSilent` on `household/home`.
10. **The 5.4a sequence**: read, act, re-read under T write; R becomes the coordinator; leaves before joins; the
    verify polls (250, 500, 1000 ms, cap 2 s); **C is taken under T write, then T is downgraded** (no reader can
    reach C between the regroup and the play); members' queued volumes are superseded.
16. **Grouping never settles** (`CommandSpec.settlesOnApply()`, 4d, platform-core): grouping commands publish their
    re-read before success, so a settling window would only go stale. `group/toggle` decides from its fresh read
    under T write, not from `before`.
17. **Lock budgets** (rule 6): a relative command's 5 s covers only lock waits before its first device call; later
    waits use the command deadline; never plain `tryLock()`.
18. **Favourites route by `r:type` and exact scheme lists**; a `shortcut` is never playable; a queued favourite is
    appended with `PlayMode` unchanged (owner question 4).
19. **Sleeping portables** (`VanishedDevices` reason `sleeping`) stay registered offline (503); other vanished
    players are `gone` (404). Owner question 6. A restart loses the key a portable had, so one that is asleep at
    startup is registered only if it is pinned (key from the pin, name from the key); an unpinned one is 404 until it
    wakes (holding its name across restarts needs persistence, which is out of scope). Until it wakes, a pinned sleeping
    room's `name` in the catalogue is its key (the real name is not known); it takes the real name when it wakes.
    A group volume writes only the members the catalogue has seen (it reads the catalogue and its topology as one
    publication): a member the link's cache has but the assembler has not catalogued yet is left out, because its cap
    is not known, rather than written at a global cap above its own. A member the assembler has seen but gave no key
    is still written under the global cap.
    `GET /v1/catalogue` reads the catalogue and the topology it was built from as one publication, so a room's
    `coordinator` never comes from a newer topology than the room list.
20. **Discovery hardening**: a household counts only after `GetHouseholdID` over TCP confirms it, and speaker
    addresses in SSDP and `ZoneGroupState` exclude loopback, 0/8, link-local, multicast, broadcast and our own
    address.
21. **NOTIFY limits come from the JDK's `HttpServer` properties** (5 s request and response, 64 connections), set
    by the listener's factory; a 413 on a verified subscription is a gap; 256 KB is provisional.
11. **Streams**: http becomes `x-rincon-mp3radio://`, https stays https until 4e (PLAN §5.6).
12. **`invalidMembers`** is a sorted, comma-separated string: the platform's problem extensions are strings.
13. **Shared code moves to `platform-core`** (4.0, PLAN §2): Sonar's duplication gate would fail copies.
14. **SSDP** also requires port 1400 and the device-description path in `LOCATION` (PLAN §5.2), and every
    `Location` from `ZoneGroupState` is an IPv4 literal on that port: the service only ever connects to speaker
    addresses, never a client's URL.
15. **AirPlay** is allowed and labelled until 4e (above).

## Open questions for the owner

Product decisions only; everything else above is defaulted and can be changed in review.

1. **Per-room caps above the global one.** `max-volume-per-room` *replaces* `max-volume` for that room, so a room can
   be allowed louder than 60. The safer alternative is "per-room caps can only lower". Default: replaces.
2. **AirPlay.** Should any command be refused while a room is playing AirPlay (for example so the deck can't pause
   someone's phone)? Default: everything is allowed; revisit after 4e's AirPlay checks.
3. **Volume up above the cap.** If someone sets a room above its cap in the Sonos app, the deck's volume-up does
   nothing (it never lowers). Alternative: it snaps the room down to the cap. Default: nothing.

Added by the review (the three above stand):

4. **Queued favourites.** A playlist or album favourite is **appended** to the room's queue and played from its
   first track, leaving shuffle and repeat as they are; the queue grows with each play. Alternatives: replace the
   queue, or turn shuffle off first. Default: append, leave `PlayMode` alone, document it in `docs/API.md`; check 21
   shows what shuffle does.
5. **Stream formats.** Which formats will liminal send? Default: v1 promises live MP3 and AAC over http or https;
   check 3 tries AAC and FLAC.
6. **Sleeping portable speakers.** A portable that has gone to sleep can be shown offline (commands get 503, the
   room stays in the catalogue) or gone (404). Default: offline.

## Changes in this PR, outside STEP-4.md

- **PLAN §2:** the sonos-service packages; shared code in `platform-core` (4.0).
- **PLAN §3.1:** `invalidMembers` is a comma-separated string.
- **PLAN §3.3:** readers behind a queued writer (interpretation 1); timed lock waits and the 5 s limit for relative
  commands (before the first device call only); the coordinator-changed retry; the lock levels; C taken under T
  write before the downgrade; `supersedeQueued` per member for group volume.
- **PLAN §4:** the Sonos section rewritten (pins, household id, per-room caps, `favourites-refresh`).
- **PLAN §5.1:** state fields; volume up and down; `group-volume`'s rules; validation of `to`; the failure table
  reference.
- **PLAN §5.2, §5.3:** `LOCATION` port and path; household by hashed id; rooms never unregistered (`gone`).
- **PLAN §5.4a:** the sequence detail, the verify poll and the step 8 order.
- **PLAN §5.5:** match by id; `r:type`; the scheme lists; the provisional container route; append.
- **PLAN §5.6:** the URI forms; v1's formats.
- **PLAN §5.7:** the probe, reconciliation, the anchor, the online rules, `VanishedDevices` reasons.
- **PLAN §5.8:** the token, the check order and statuses, lanes, SEQ wrap, `eventsSilent`, the JDK limits, 413 as a
  gap.
- **PLAN §8:** the Sonos PIT shards.
- **PLAN §10 step 4:** split into 4.0 to 4f; the hardware checks gathered, with the two AirPlay checks.
- **PLAN §10 step 8:** the artwork proxy, part of v1 since 2026-12-07.
- **`config.example.yaml`:** the `home` and `sonos` sections.
- **AGENTS.md:** the rule-1 wording for lock waits, and new deliberate decisions: the Sonos ones of plan v1, then
  group volume superseding members' queued volume, `settlesOnApply`, the Sonos toggle's fresh read (the "about 1 s"
  decision scoped to Hue), the `DeadlineExchange` shape, and the NOTIFY listener's JDK limits.

## Review log

**2026-12-07, plan v1 → v2.** Three review lenses, then a refuter that judged every finding:
- **Locks and concurrency** (12 findings, L1–L12), **protocol** (12, P1–P12), **build, security and testability**
  (12, B1–B12): **36 findings**, 3 marked blocker (L1, L2, B1).
- **Refuter verdicts:** **31 accepted or modified** and folded in above (L1, L2 and L10's one sentence merged into
  one change; L6 modified to send command and verify reads to the room's own player rather than an anchor; P8 and
  P9 with owner questions); **2 rejected** (L10's write-phase budget, keeping only its sentence on how long T write
  is held; B3's `LockWaits` seam, absorbed into L9's `hasQueuedThread` waits); **3 hardware checks only** (P3, the
  no-`res` URI form, check 11; P6, shuffle and a full queue, check 21; P7, per-token SUBSCRIBEs, check 20).
- **Owner questions** 4–6 added with safe defaults; 1–3 stand.
