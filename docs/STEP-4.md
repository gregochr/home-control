# Step 4: sonos-service

Status: **plan v1** (2026-12-07), not yet reviewed. It turns `docs/PLAN.md` §5 (sonos-service), §3.3 (queues and
locks), §4 (configuration), §8 (testing), §9 (operations) and step 4 of §10 into PRs Sonnet can build. Where this
file and PLAN disagree, PLAN is updated in the same PR as this file ("Changes in this PR, outside STEP-4.md").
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
| `device` | 4a | The seam: `SonosTransport`, `DeviceListener`, `CallResult`, `Refusal`, the neutral records (`PlayerId`, `Player`, `Topology`, `Group`, `TransportState`, `PlayerReport`, `Favourite`, `StreamTarget`) | JDK, `platform-core` | `sonos-service-rest` |
| `upnp` | 4a, 4d | SOAP, secure XML, parsers and writers, fault mapping, the calls; 4d adds favourite routing and the play sequences | `device`, JDK (incl. `javax.xml`), slf4j, `platform-core` | `sonos-service-upnp` |
| `upnp.link` | 4b | SSDP, address choice, topology cache, player health, subscriptions, the NOTIFY listener, SEQ, coalesced reads, probe, reconciliation, the `SonosTransport` implementation | `upnp`, `device`, the same libraries | `sonos-service-link` |
| `room` | 4c | Keys, pins, the catalogue, the favourites cache, room and household state, the `FamilyProjection`, availability | `device`, `platform-core` | `sonos-service-rest` |
| `command` | 4c, 4d | Specs, validation, the enqueue path, the lock layer, the executor and its runners | `device`, `room`, `platform-core` | `sonos-service-rest` |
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
  - `upnp..` (link included) depends only on `upnp..`, `device`, `java..`, `javax..`, `org.slf4j..` and
    `org.gregochr.home.platform.core..`; no Jackson, since everything is XML;
  - `room` and `command` don't depend on `upnp..`;
  - no service depends on another (`..hue..`, `..deck..`);
  - the shared rules: no standard streams, generic exceptions, java.util.logging or field injection.

  `SonosTestRulesArchitectureTest` copies hue's test rules (no `Thread.sleep` in tests).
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
- **Coverage never depends on thread interleaving.** JaCoCo's per-class gate failed twice on CI in step 3 because a
  branch was only reached when one thread lost a race. So every branch has a deterministic test: a held response, a
  latch, or a deadline already in the past. In particular:
  - a lock-wait timeout is tested with the deadline already passed (the lock layer fails at once without waiting);
  - the coalescer's "pending" branch is tested by holding the first read's response at the fake, not by racing;
  - the SUBSCRIBE/initial-NOTIFY race is tested by holding the SUBSCRIBE response while the fake sends the NOTIFY.
  Stress tests (seeded random mixes) assert invariants only; no branch may rely on them for coverage.
- **Real network in tests.** Every test server binds `127.0.0.1:0`. The test rig's **connect timeout is generous**
  (`TestPatience.NETWORK`, 20 s), never production's 2 s: a cold socket under a loaded runner outlasted 2 s in step
  3. Only tests *about* a deadline use a short real deadline (about 200 ms) against a stalling fake, and they assert
  the result, never a measured duration.
- **PIT patience.** `TestPatience.PATIENCE` (from `home.test.patience`, 3 s under the `pit` profile) for pure thread
  hand-offs; `TestPatience.NETWORK` (fixed, 20 s) for anything that waits on a socket. 4.0 moves the class into
  `platform-core`'s test fixtures.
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
    future at the deadline, a capped body. It returns a sealed `Exchange`: `Answered(status, headers, body)`,
    `TooLarge`, `Failed(FailureKind)`, `TimedOut(stage, ownDeadline)`;
  - `FailureKind`: `CONNECT_REFUSED`, `NO_ROUTE`, `RESET`, `OTHER`, from the cause chain as hue's `FailureMapper`
    does today. **TLS classification stays in hue** (it checks `SSLException` first, then delegates), so
    `platform-core`'s ArchUnit allow-list gains nothing (`javax.net.ssl` stays out).
  - hue's `BridgeTransport` and `FailureMapper` become thin adapters over these, keeping `BridgeResult`.
- **`…platform.core.time`**: `Waiter` and `ClockWaiter`, moved. The test waiters hue uses (`ParkingWaiter`,
  `AdvancingWaiter`, `BlockingWaiter`) move to `…platform.core.testing` if both services use them; otherwise they
  stay.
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

### The seam (`device`)

`SonosTransport` is everything the service needs from the speakers. 4a defines it whole; 4a implements the single
calls in `upnp`, 4b implements the rest and the class that implements the interface, 4d adds the play sequences.
Every call takes an `Instant deadline` and returns a `CallResult<T>`; none throws for a device failure.

```java
public interface SonosTransport {
    Optional<Topology> topology();                                   // the last published, never blocks
    CallResult<Topology> readTopology(Instant deadline);             // synchronous GetZoneGroupState; publishes it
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
  - `TimedOut(Step step, boolean ownDeadline)`;
  - `ApiDisabled(Step step)`: HTTP 401 or 403;
  - `BadAnswer(Step step)`: another status without a fault, a body over the cap, unparseable or rejected XML.
- **`Refusal`** is the neutral meaning of a fault, so the command layer never sees UPnP codes:
  `NOT_AVAILABLE_NOW` (701, 711), `UNPLAYABLE` (714), `NOT_COORDINATOR_OR_UNPLAYABLE` (800, resolved by the
  command layer, below), `FIXED_VOLUME` (whatever the speaker returns for `SetVolume` on fixed output, provisionally
  none: it is pre-checked from state), `INVALID_ARGS` (402), `OTHER` (anything else, with the code).
- **`PlayerId`** wraps the RINCON UUID. It never leaves the service: `toString()` is `"PlayerId[redacted]"`, and
  the `room` package turns it into a hashed id for output.
- **`Topology`** is immutable: the household's visible players (`Player`: id, room name, address, `bootSeq`,
  model if known), groups (coordinator to members), invisible and satellite players (kept only so they are never
  mistaken for rooms), vanished devices, and `long readSeq` (4b).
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
- **A stale pooled connection** (`RESET` before any response bytes) is retried once, at once, on a new connection,
  **except** for calls that aren't idempotent: `Next`, `Previous`, `AddURIToQueue`. For those a first reset fails
  the call as `BadAnswer(step)` with reason `connection-reset` and doesn't count as a hard failure, because the
  speaker may have acted.
- **Fault parsing**: an HTTP 500 whose body is a SOAP `Fault` with `UPnPError/errorCode` becomes `Refused` through
  `UpnpFaults`:

  | errorCode | `Refusal` |
  |---|---|
  | 701 Transition not available, 711 Illegal seek target | `NOT_AVAILABLE_NOW` |
  | 714 Illegal MIME-type | `UNPLAYABLE` |
  | 800 (Sonos: not the coordinator, or the content can't be played) | `NOT_COORDINATOR_OR_UNPLAYABLE` |
  | 402 Invalid args | `INVALID_ARGS` |
  | anything else (401, 501, 7xx, 8xx, unknown) | `OTHER`, with the code |

  An HTTP 401 or 403 is `ApiDisabled`; a 404 or another status without a parsable fault is `BadAnswer`.
- **Logging**: never a SOAP body, a URI or metadata (they can carry music-service tokens, PLAN §5.8). A call logs
  its action, the player's hashed id and the result kind. Query strings in anything logged are redacted. A
  log-capture test asserts no fixture URI or `r:resMD` fragment appears at DEBUG or TRACE.

### Secure XML

- **`SecureXml`** is the only factory for parsers. It uses StAX (`XMLInputFactory`) with
  `SUPPORT_DTD = false`, `IS_SUPPORTING_EXTERNAL_ENTITIES = false`, `IS_REPLACING_ENTITY_REFERENCES = false`,
  `ACCESS_EXTERNAL_DTD = ""`, `ACCESS_EXTERNAL_SCHEMA = ""` and secure processing; and **any `DTD` event rejects the
  document**, whether or not it declares entities. Parsers never use `DocumentBuilderFactory` or `Transformer`.
  Writers use `XMLOutputFactory` only.
- **Layers** (PLAN §5.8): a NOTIFY body is a `propertyset`; `LastChange` is parsed as a second document after the
  first parse has unescaped it; `CurrentTrackMetaData` (DIDL, escaped again) as a third. A Browse `Result` is a DIDL
  document; each item's `r:resMD` text is itself a DIDL document, kept as a string (unescaped once, by the parse of
  `Result`) for passing on as metadata, and parsed only for its class and item id.
- **Bounds**: a document deeper than 32 elements or with more than 10,000 elements is rejected (`BadAnswer`), so a
  hostile speaker or spoofer can't make the parser work hard.
- **Tests** (each a fixture): an external entity (`file:///etc/passwd`), a billion-laughs expansion, a DOCTYPE with
  no entities, XInclude, and the same three nested inside an escaped `LastChange` and inside a DIDL `r:resMD`: all
  rejected, and none reads a file or expands (asserted with a canary file in a temp directory).

### Parsers

Each is a pure function from text to records, tested from fixtures.

- **`ZoneGroupStateParser`**. Accepts both roots, `<ZoneGroupState><ZoneGroups>…</ZoneGroups><VanishedDevices/>`
  and the older `<ZoneGroups>`. For each `ZoneGroup`: `Coordinator` and its `ZoneGroupMember`s with `UUID`,
  `ZoneName`, `Location`, `BootSeq` and `Invisible`, and the `Satellite` children. Rooms are visible members
  (PLAN §5.3); invisible members and satellites are recorded as non-rooms. `VanishedDevices` are recorded.
  A `Location` must be `http://<IPv4 literal>:<port>/xml/device_description.xml` with the configured speaker port
  (1400 in production, any in tests); a member with another `Location` is dropped and logged once by hashed id.
- **`LastChangeParser`**: AVTransport (`TransportState`, `AVTransportURI`, `CurrentTrackURI`,
  `CurrentTrackMetaData`, `EnqueuedTransportURIMetaData`) and RenderingControl (`Volume` and `Mute` for channel
  `Master` only, `OutputFixed`). Unknown variables are ignored. The result is a partial `PlayerReport`: only what
  the event carries.
- **`DidlParser`**: `dc:title`, `dc:creator`, `upnp:album`, `upnp:class`, `r:streamContent`, item `id`. Radio
  track text comes from `r:streamContent`: split on the first `" - "` into artist and title, else all title.
  Sonos placeholders (`ZPSTR_CONNECTING`, `ZPSTR_BUFFERING` and any `ZPSTR_*`) are treated as absent. Every text
  goes through `DeviceText` (control characters and `$(` stripped, cut to 200) before it leaves the parser.
- **`BrowseParser`** (`Browse` of `FV:2`, `BrowseDirectChildren`, `RequestedCount` 100): `NumberReturned`,
  `TotalMatches`, and for each item its id, title, `res` (may be **absent**, spike C3), `r:resMD` (string), and the
  `upnp:class` read from inside `r:resMD`. Paging continues from `StartingIndex` until every match is read, at
  most 500 favourites.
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
  `res` with `protocolInfo` (`http-get:*:audio/mpeg:*` for an mp3radio URI, `http-get:*:*:*` otherwise). The title
  is cut to 200 characters before writing. The resulting string becomes one SOAP argument, escaped again by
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
    a two-room group, a standalone room, the older `ZoneGroups` root, a `VanishedDevices` entry, a member with a bad
    `Location`;
  - SSDP replies (text): two households, a reply whose `LOCATION` host differs from its source, a wrong port;
  - LastChange: AVTransport playing from the queue, radio with `r:streamContent`, radio with `ZPSTR_CONNECTING`,
    TV, line-in, AirPlay (`x-sonos-vli:` provisional), a group member (`x-rincon:`); RenderingControl volume, mute
    and fixed output;
  - property sets: ZoneGroupTopology, ContentDirectory with `FavoritesUpdateID` and `ContainerUpdateIDs`;
  - Browse `FV:2`: a radio station (`x-sonosapi-stream:`), an HLS radio, a music-service playlist
    (`x-rincon-cpcontainer:`), a Sonos playlist (`file:///jffs/settings/savedqueues.rsq#3`), a single track, **two
    favourites with no `res`** (one whose `r:resMD` class is a container, one a broadcast), a favourite with `&`,
    `<` and `]]>` in its title, and a two-page result;
  - SOAP answers for every call, faults 402, 701, 711, 714, 800 and 501, an empty 401, a 403, a malformed body;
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
  every file under the fixtures directory for:
  - a `RINCON_` id (any case) not in the fake set, including inside SIDs, `x-rincon:` URIs and `SA_RINCON` tokens'
    player parts;
  - a `Sonos_` household id not in the fake set;
  - a 6- or 8-octet hardware address, any separator, and a 12-hex-character run that isn't part of a fake id
    (RINCON ids embed MACs; device descriptions carry `serialNum`);
  - an IPv4 address outside the RFC 5737 ranges (127.0.0.1 is allowed only in test sources, never fixtures);
  - a URL whose host isn't an RFC 5737 address, `example.com`, `example.org` or a `.invalid` name;
  - an `sn=` other than `sn=1`, a `#Svc…-<x>-Token` whose `<x>` isn't `0`, and a `spotify:`, `ra.`, `pl.` or
    `x-sonos-http:` id that isn't all zeros;
  - a `ZoneName`, `dc:title`, `dc:creator`, `upnp:album` or `r:streamContent` value that isn't on the placeholder
    list (names are allow-listed, not scanned for, because no pattern finds a real room name).

  The scanner's own tests build their positive samples at run time (random hex), so no real-looking id is
  committed anywhere.

### 4a tests

- **SOAP**: each call's exact envelope (action, argument order, escaping); each `CallResult` case; the overall
  deadline with a stalling `FakeSpeaker` (headers, then a body that never ends) → `TimedOut`, and the next call opens
  a new connection; the 2 MiB cap; the reset retry for idempotent calls and its absence for `Next`, `Previous` and
  `AddURIToQueue`; 401 and 403 → `ApiDisabled`; the log-capture test.
- **Fault mapping**: each row of the table, from fixtures.
- **Parsers**: every fixture above, each with its own named test; transport-state and source-kind tables, a test
  per row; `ZPSTR_*`; `r:streamContent` splitting; sanitising; the depth and element bounds.
- **Secure XML**: the attack fixtures, at each layer.
- **Writers**: the round trips above.
- **Fixture scan**, and the scanner's own positive and negative cases.
- **`FakeSpeaker`** (test code, used from 4a on): a JDK `HttpServer` on `127.0.0.1:0` that serves fixtures per
  action, returns programmed faults and statuses, stalls on demand, records requests, and has the latches. 4b adds
  SUBSCRIBE, UNSUBSCRIBE and a raw-socket NOTIFY sender (the JDK client can't set `Host`, send a custom method body
  as a trickle, or lie about its length).

## 4b: discovery, subscriptions and the listener (`upnp.link`)

### Discovery (PLAN §5.2)

- **SSDP** through an `SsdpChannel` interface (send bytes, receive until a deadline). M-SEARCH for
  `urn:schemas-upnp-org:device:ZonePlayer:1`, `MX: 2`, sent **three times** 500 ms apart, replies collected until
  3 s after the first send. The production channel is a `MulticastSocket` bound to `sonos.ssdp-port` (1905) on the
  chosen interface. Its target address and interface are constructor parameters, so a CI test covers it with
  unicast on loopback; a `real-device` test sends real multicast in 4e.
- **A reply is accepted only if** its `LOCATION` is `http://<host>:<speaker port>/xml/device_description.xml` and
  `<host>` equals the datagram's source address (PLAN §5.2). It yields the player id (`USN`), household
  (`X-RINCON-HOUSEHOLD`) and boot sequence. Anything else is dropped and counted, never logged with content.
- **Seeds**: if a round finds nothing, each `seed-ips` entry (an IP literal, speaker port implied) is asked for
  `GetHouseholdID` and the device description.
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
- **Triggers** for a read, all coalesced (below): a ZoneGroupTopology NOTIFY (a trigger only, never trusted as
  the payload, PLAN §5.3), reconciliation every **5 minutes**, discovery, a command's request (`refresh`), and a
  call that found a player at an address that no longer answers.
- **Listeners** are told after publication, outside any lock: the subscription manager, the anchor choice, and
  4c's catalogue and state.

### Player health

`PlayerHealth` holds each player's `online` and `apiDisabled`, fed by **every** call to that player, command calls
included (as hue's `BridgeHealth`):
- **Hard failures**, which mark the player offline at once: `CONNECT_REFUSED`, `NO_ROUTE`, a second `RESET`, a
  SUBSCRIBE or renewal that fails to connect, and **two consecutive** `TimedOut` results that each ran their own full
  deadline. A call cut short by a command's deadline, or a lock-wait failure, never counts.
- **Back online** only on our own successful call to that player (a SOAP answer, or a SUBSCRIBE or renewal accepted).
  **Never from a NOTIFY**: NOTIFY content is a display hint only (PLAN §5.8), and a spoofed one must not bring a
  player back.
- **`apiDisabled`** on 401 or 403 from SOAP or SUBSCRIBE; logged once at WARN with a pointer to SETUP.md
  (Connection Security in the Sonos app, PLAN §5.7); cleared by the next success.
- On every change, `statusChanged(player)` goes to the listeners; returning online also triggers `ensure` for its
  subscriptions and a full read of each service.

### Subscriptions (GENA, PLAN §5.7)

- **What is subscribed**: AVTransport and RenderingControl on **every visible player**; ZoneGroupTopology and
  ContentDirectory on **one anchor player**: the online visible player with the lowest hashed id. The anchor moves
  when it goes offline or leaves the topology, and both its subscriptions move with it. Event paths:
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
  | `Active(sid, token, renewAt, expiresAt)` | live | nothing | at `renewAt` → `Renewing` |
  | `Renewing(sid, token)` | renewal in flight | nothing | 200 → `Active` (same SID; a different SID is adopted with a full read); **412 → `Absent`, then SUBSCRIBE at once**; connect failure → `Absent` + hard failure; timeout → one retry after 10 s, then `Absent` |

  - Transitions happen under the manager's lock, which is never held during I/O. Each entry carries a generation;
    a result for an older generation is discarded (and its SID unsubscribed, best effort).
  - **Re-subscribe triggers** (PLAN §5.7): a renewal's 412; `expiresAt` passing without a successful renewal; a
    player's address or `BootSeq` changing in the topology (the entry is dropped locally and re-created: the old SID
    died with the reboot, or lives at an address that may now be another device); the anchor moving.
  - A player that leaves the topology has its entries dropped locally, with no UNSUBSCRIBE.
  - **Shutdown**: every `Active` SID is unsubscribed in parallel, best effort, within **2 s in total** (PLAN §3.3
    step 5).
- **The SUBSCRIBE/initial-NOTIFY race.** The speaker sends its first NOTIFY (SEQ 0, the full state) at once, on
  another connection, so it can arrive **before** the SUBSCRIBE response is parsed (spike C4: within 0.5 s). With
  SID-only matching that NOTIFY would get 412 and the speaker would drop the brand-new subscription. The token
  fixes it: a NOTIFY to a token in `Subscribing` is accepted and **held** (its lane is paused) until the response
  arrives. If the response's SID equals the NOTIFY's, the held events are processed; if it differs or the
  SUBSCRIBE fails, they are discarded and a full read is scheduled.
- **Initial event missing**: no NOTIFY within **10 s** of an `Active` subscription's start → a full read of that
  service, and the subscription counts as *silent*. `household/home.eventsSilent` is true while any subscription
  is silent (a NOTIFY to it clears it). That is the field that says "check ufw 3400/tcp and `advertise-ip`".

### The NOTIFY listener (PLAN §5.8)

- **JDK `HttpServer`** on `0.0.0.0:<event-port>`, one context `/notify/`, a virtual-thread executor behind a
  **semaphore of 32**: a request that can't take a permit at once gets **503** and the connection is closed, before
  any body is read.
- **Checks, in this order**, each with its status:
  1. a permit (503);
  2. method `NOTIFY`, else **405** (`OPTIONS` included);
  3. path `/notify/<32 hex>`, else 404;
  4. `Host` exactly `<advertise-ip>:<event-port>`, else 403 (spike C4: an IPv4 literal with the port);
  5. the remote address is a known player address in the current topology, else 403;
  6. `NT: upnp:event` and `NTS: upnp:propchange` present, else 400;
  7. the token is known, else **412**: a speaker still sending to a previous process's subscription drops it;
  8. the `SID` header equals the token's subscription's SID (or the subscription is `Subscribing`, above), else
     412;
  9. the remote address equals that subscription's player address, else 403;
  10. a `Content-Length` over **256 KB** → 413 without reading; a chunked body is read up to 256 KB, then 413;
  11. the body is read within **5 s** of the request's start, else the exchange is closed;
  12. 200 at once; processing is asynchronous.
- **The 5 s read limit** must release the handler thread, which a blocked read on a trickling client would hold. The
  listener arms a scheduled close of the exchange at the limit. A test with a raw socket that sends headers and then
  one body byte per second proves the handler returns and the permit is released by the limit (a short limit in the
  test). If closing the exchange doesn't unblock the read on this JDK, Sonnet sets
  `sun.net.httpserver.maxReqTime` and `maxRspTime` in `SonosServiceApplication.main` before any `HttpServer` exists,
  records the reason in the class's Javadoc, and the test runs in its own forked JVM.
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
  more than 60 s) and its own shutdown hook, since it lives outside Spring MVC.

### Full reads, the probe and reconciliation

- **`CoalescedReads`**, per (player, service): `Idle`, `Running` or `RunningWithPending`. A request while
  `Running` makes it `RunningWithPending`; any further request changes nothing. When the read ends, a pending one
  starts. So a burst of any size causes **at most two** reads (PLAN §5.7). Reads run on virtual threads.
- **What a full read is**: AVTransport: `GetTransportInfo`, `GetMediaInfo` and `GetPositionInfo`;
  RenderingControl: `GetVolume`, `GetMute` and `GetOutputFixed`; ZoneGroupTopology: `GetZoneGroupState`;
  ContentDirectory: `favouritesChanged()` (4c's cache re-browses, coalesced in its own right).
- **The probe** (`sonos-link` scheduler, every **60 s**): for **every visible player** (not only coordinators:
  interpretation 8), `GetTransportInfo` and `GetVolume`, in parallel, each with its own 5 s deadline. Results feed
  `PlayerHealth`. If a coordinator's transport state or any player's volume differs from what the listeners were
  last told, a full read of that service is requested. This is what recovers **lost NOTIFYs** within a minute.
- **Reconciliation**: `GetZoneGroupState` every 5 minutes, through the coalescer; a lost topology NOTIFY is
  recovered by it.
- **Recovery cases**, each with a test:
  - a SEQ gap → full read;
  - a lost NOTIFY with no gap (the last event of a burst) → the probe's mismatch → full read;
  - a lost topology NOTIFY → reconciliation;
  - a speaker that rebooted → `BootSeq` change → re-subscribe; its old SID's renewal gets 412 → fresh SUBSCRIBE;
  - a speaker that vanished → its calls and the probe fail → offline; the topology drops it or lists it in
    `VanishedDevices` → 4c marks its room `gone`;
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
- **SSDP**: the parser from fixtures; `LOCATION` host mismatch and wrong port dropped; three sends; the receive
  window; two households; seeds when SSDP finds nothing; the production channel covered by a unicast loopback test.
- **Household choice**: one, several, a pinned id, an unknown pinned id, a second household appearing later.
- **Local address**: every refused range, the override, the multicast fallback, eventing off when refused.
- **Topology cache**: an older `readSeq` finishing later doesn't overwrite a newer one; listeners told once per
  publication.
- **Player health**: each hard failure; one timeout isn't offline, two are; a cut-short timeout and a lock-wait
  failure don't count; back online only on our own success; a NOTIFY never brings a player online; apiDisabled set
  and cleared.
- **Subscriptions**: every row of the state table; renewal at 80% of the returned timeout; a different SID on
  renewal; **a burst of 20 topology events causes no duplicate SUBSCRIBE**; a stale generation's result is
  discarded and unsubscribed; address and `BootSeq` changes re-subscribe; the anchor moves; shutdown unsubscribes
  everything within 2 s (a fake that never answers one UNSUBSCRIBE doesn't hold the rest).
- **The race**: SUBSCRIBE response held; NOTIFY SEQ 0 sent; response released with the same SID → the event is
  applied; with a different SID → discarded and a full read; SUBSCRIBE failing → discarded.
- **Listener** (raw-socket client against the real `HttpServer`): every check and status in order; a trickling body
  cut at the limit with the handler released; 33 concurrent requests → the 33rd gets 503; oversized
  `Content-Length` → 413 unread; chunked over the cap → 413; XXE in a body rejected and the lane survives.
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

### Packaging and the image

- `spring-boot-maven-plugin`, `SonosServiceApplication`, and the `ServiceDescriptor` bean (`sonos`).
- `image.yml`'s build-only matrix gains `sonos-service` with `port: "8781"`. The Dockerfile's pom-only prefetch
  already compiles the pom tree, so nothing else changes there. `compose.yaml` already has the `sonos-service`
  entry with `network_mode: host`, which SSDP and NOTIFY need.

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
      favourites: {radio6: "0123456789abcdef"}
  ```

  The rules are hue's, through 4.0's `PinChecks`: a pin renames and wins a collision; two names deriving one key
  leave both unresolved unless pinned; a pin matching nothing is listed in `household/home.unresolved` and logged;
  malformed or duplicate pins fail startup.
- **Renames** log `INFO key changed kind=rooms from=<old> to=<new>` (never a device name) and emit
  `catalogue-changed`.
- **Never unregistered** (as hue, STEP-3): a room whose player leaves the topology (or is listed in
  `VanishedDevices`) stays registered with reported `{"id": …, "online": false, "gone": true}`; its commands get
  404; it comes back if the player returns. A favourite that disappears simply leaves the cache (favourites have no
  queue). New rooms are registered **before** the catalogue that names them is published.

### The catalogue and the favourites cache

- **`GET /v1/catalogue`**, served from memory, never causing speaker traffic:

  ```json
  {"rooms":[{"key":"lounge","id":"…","name":"…","model":"…","coordinator":"lounge","volumeCap":60}],
   "favourites":[{"key":"radio6","id":"…","name":"…","type":"radio","playable":true}],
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
   "source":"radio","favourite":"radio6","streamTitle":null}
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

**The rules.** Every one is enforced in code: `HouseholdLocks` keeps a per-thread record of what the thread holds
and throws `IllegalStateException` on a violation, so a wrong order fails a test instead of deadlocking one day.
1. **T first.** T is never requested while the thread holds C, V, or any other lock (rule 5's levels).
2. **No upgrade.** A thread holding T in read mode never requests write mode (that self-deadlocks). A command
   chooses its mode before it takes T.
3. **Downgrade only.** Write → read is done by taking read while holding write, then releasing write, which
   `ReentrantReadWriteLock` grants at once to the write holder.
4. **At most one of C and V, and at most one of either.** Never C and V together, never two Cs, never two Vs.
5. **Levels.** Locks are taken in strictly increasing level: T (1) → C or V (2) → the `RoomStates` lock (3) → a
   platform queue lock (4, through `updateReported` or `clearSettling`) → the state-store lock (5). Levels 3–5 are
   held briefly and never across I/O; levels 4 and 5 are taken one at a time by the platform.
6. **Timed waits.** Every T, C and V acquisition is `tryLock(remaining)`, where `remaining` is measured on the
   injected clock up to the lock deadline. A deadline already passed fails **without trying** (deterministic tests).
   The lock deadline is the command's deadline (`max-run`), except for **relative commands** (those with a
   `staleAfter`), whose locks wait at most **5 s** from their start: a nudge that has waited 5 s behind someone
   else's sequence is as stale as one that waited in its queue (interpretation 1). A failed wait is
   `Failed(device-timeout)` with `failedStep: lock` and `reason: lock-wait`, and never counts towards offline.
7. **Interrupts.** An interrupted wait rethrows `InterruptedException` (the executor's signature allows it); a
   catch that doesn't rethrow restores the flag. Every lock is released in `finally`, in reverse order.
8. **Link threads take none of T, C or V.** NOTIFY processing, renewals, the probe and full reads touch only the
   `RoomStates` lock and the platform's locks.
9. **Platform hooks never reach device locks.** Spec hooks are pure, `AvailabilityCheck` reads volatile flags, and
   the platform never calls an executor under a queue lock.

**Why it can't deadlock.** A deadlock needs a cycle of threads, each waiting for a lock another holds. By rule 5
every thread acquires locks in strictly increasing level, with one exception, the downgrade (rule 3), which never
blocks; nothing re-enters a lock it holds. Platform and link threads start at level 3 or above and never go back down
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
deadline, inside the command's 30 s.

| Command | PR | T | Then | Device calls under the locks |
|---|---|---|---|---|
| play, pause, next, previous | 4c | read | C(coordinator) | 1 (+ on fault 800, one topology re-read and one retry, below) |
| `playpause` | 4c | read | C(coordinator) | `GetTransportInfo`, then `Play` or `Pause` |
| set volume | 4c | read | V(coordinator) | `SetVolume` on the room's own player |
| volume up, down | 4c | read | V(coordinator) | `GetVolume`, then `SetVolume` (or none) |
| `group-volume` | 4c | read | V(coordinator) | `SetVolume` on each member, in key order |
| group, ungroup, `group/toggle` | 4d | write | — | `GetZoneGroupState`, at most one join or leave, `GetZoneGroupState` (+ one verifying re-read) |
| favourite or stream, no `members`, no `volume` | 4d | read | C(coordinator) | favourite: `Browse`, then direct (`SetAVTransportURI`, `Play`) or queued (`AddURIToQueue`, `SetAVTransportURI`, `Seek`, `Play`); stream: `SetAVTransportURI`, `Play` |
| favourite or stream with `members` or `volume` | 4d | write, then downgraded to read | C(new coordinator), after the downgrade | write part: `GetZoneGroupState`, one `SetVolume` per target room, the leaves and joins, `GetZoneGroupState`; read part: as the row above |

The coordinator is resolved **at run time** from the topology cache while T is held (PLAN §3.3), never at enqueue.

**The coordinator changed underneath.** T orders *our* commands only; someone in the Sonos app can regroup at any
time. A transport call refused with `NOT_COORDINATOR_OR_UNPLAYABLE` (800) is followed, still under T read, by a
synchronous topology re-read. If the room's coordinator changed, the command releases C(old), takes C(new) (rule 4
holds: one C at a time) and retries **once**. Otherwise 800 is a refusal (below).

### Command specs (PLAN §3.3, §5.1)

`SonosSpec` is sealed. All hooks are pure; anything they need (the room's key, the default coordinator's key, a
clamped value) is fixed at enqueue.

| Command | PR | Family | `dependsOn` | Reads at run time | Stale after | `covers` | Combines |
|---|---|---|---|---|---|---|---|
| `play`, `pause` | 4c | — | `grouping` | no | 5 s | — | no |
| `playpause` | 4c | — | `grouping` | yes (the device) | 5 s | — | never (pairs never cancel) |
| `next`, `previous` | 4c | — | `grouping` | no | 5 s | — | no |
| `volume-up`, `volume-down` | 4c | — | `volume` | no | 5 s | — | an adjacent step **in the same direction** merges: steps add |
| `set-volume` | 4c | `volume` | — | no | never | earlier `set-volume` | no |
| `group-volume` | 4c | — | `grouping` | no | never | — | no |
| `group` | 4d | `grouping` | — | no | never | every earlier `grouping` command | no |
| `ungroup` | 4d | `grouping` | — | no | never | every earlier `grouping` command | no |
| `group-toggle` | 4d | `grouping` | `grouping` | yes (`desired`, else `reported`) | never | nothing | never |
| `favourite` | 4d | — | `grouping`, plus `volume` when `volume` is given | no | 5 s | — | no |
| `stream` | 4d | — | as `favourite` | no | 5 s | — | no |

- **`desired`**: `set-volume` → `{"volume": min(value, cap)}`; `group(to=X)` → `{"coordinator": null, "members":
  [self, X]}`; `ungroup` → `{"coordinator": self, "members": [self]}`; `group-toggle(before)` → the ungroup value if
  `before.members` has more than one entry and contains the default coordinator's key, else the group value with
  `X` = default; null if `before` is null (the executor then decides from its fresh read). The others have no
  family and return `before`.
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
- **Volume up and down use `GetVolume` then `SetVolume`, not `SetRelativeVolume`** (interpretation 3), under V:
  `new = clamp(current ± steps × volume-step, 0, cap)`. A relative call can't be capped without first going above
  the cap, and a speaker already above its cap (set from the Sonos app) must not be raised. If `new` equals
  `current`, or `up` finds `current ≥ cap`, nothing is sent and the outcome is `Succeeded(noop)`. `up` never lowers a
  volume that is already above the cap.
- **`group-volume`** (PLAN §5.1): T read → the room's current group from the cache → V(coordinator) → for each
  member in key order, skip a `fixedVolume` member (logged), else `SetVolume(min(value, cap(member)))`. A failed
  member doesn't stop the rest; the outcome is the **first** failure with `failedStep: volume/<room>`, else
  `Succeeded`. If every member is fixed, `conflict` with `reason: fixed-volume`. Afterwards `clearSettling` on every
  member and `refresh(player, RENDERING)` for each, so their state is re-read (PLAN §5.1). `clearSettling` clears
  every family's settling on those rooms, grouping included; accepted, since the re-read follows at once.
- **After a call**, the executor doesn't predict state: events, the requested refresh or settling show the result.

### Failure mapping

`DeviceOutcomes` turns a `CallResult` into a platform outcome. Problems carry `failedStep`, and for favourites
`room` and `favourite` (PLAN §5.5); extensions are strings.

| Result | Problem | `reason` | Counts towards offline |
|---|---|---|---|
| `Refused(NOT_AVAILABLE_NOW)` (701, 711): next on radio, pause with nothing playing | `conflict` (409) | `not-available` | no |
| `Refused(UNPLAYABLE)` (714) | `conflict` | `unplayable` (the detail says a music service may need signing in again, or the stream's format isn't supported) | no |
| `Refused(NOT_COORDINATOR_OR_UNPLAYABLE)` (800), coordinator unchanged after the re-read | `conflict` | `unplayable` at `set-uri` and `add-to-queue`, else `not-available` | no |
| `Refused(INVALID_ARGS)` (402) | `device-error` (502) | — | no |
| `Refused(OTHER)` | `device-error` | — (detail: `UPnP fault <code>`) | no |
| fixed volume (pre-check, or a `FIXED_VOLUME` refusal) | `conflict` | `fixed-volume` | no |
| `ApiDisabled` | `api-disabled` (503) | — | marks `apiDisabled` |
| `BadAnswer` | `device-error` | `connection-reset` when that was the cause | no |
| `Unreachable` | `device-offline` (503) | — | yes (hard failure) |
| `TimedOut` | `device-timeout` (504) | — | the second consecutive own-deadline one |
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
- `PUT …/volume` and `PUT …/group-volume`: `{"value": n}`, `n` a JSON **integer** 0–100 (`"50"`, `50.5` and a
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

### OpenAPI

As hue's (STEP-3): springdoc in test scope, `sonos-service/openapi.json` committed, the drift test (tagged
`spring`) with the regeneration command
`./mvnw -pl sonos-service -am test -Dtest=OpenApiDocumentTest -Dsurefire.failIfNoSpecifiedTests=false -Dhome.openapi.write=true`.
The `openapi-diff` step already loops over `*/openapi.json` and passes when the base has no file.

### 4c tests

- **Keys, ids and pins**: derivation, collisions, pins (match, unmatched, duplicate id, duplicate key, invalid key,
  invalid id, pin beats derived), the three id prefixes with fixed vectors.
- **Renames and gone**: a rename emits `catalogue-changed`; a vanished room reports `gone`, gets 404, and comes back,
  with no second `register`; a new room is registered before the catalogue names it.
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
  800 re-read and single retry, and 800 without a coordinator change; every row of the failure table.
- **The lock layer** (`HouseholdLocksTest`): every rule-violation case throws (T while holding C or V, write while
  holding read, C while holding V, V while holding C, a second C, a second V); downgrade; a deadline already passed
  fails without waiting; a lock held by another thread (released through a latch) is then acquired; an interrupted
  waiter rethrows and holds nothing afterwards.
- **Lock discipline** (`LockDisciplineTest`, `FakeSonos` holding calls on latches; the call log asserts order):
  1. two `group-volume` commands on rooms A and B of one group, the first held inside its sequence: the second
     waits; every room ends at the later value; each sequence's `SetVolume` calls are contiguous in the log (PLAN
     §3.3's test);
  2. a room-local set during a `group-volume` lands before or after the whole sequence, never inside it (PLAN §3.3's
     test);
  3. two transport commands from two rooms of one group: the second waits for the first's C;
  4. a volume nudge completes while a transport command holds C (V and C are independent);
  5. a relative command waiting more than 5 s for V fails `lock-wait` (deadline passed on the manual clock), while
     a `set-volume` in the same position keeps waiting up to its command deadline;
  6. a seeded random stress of 2,000 commands over four rooms in two groups completes with no rule violation and no
     timeout (invariants only, not coverage).
- **Enqueue** (`SonosCommandsTest`): the order of checks; each 400; 404 for gone; 503 for room, coordinator and
  `api-disabled`.
- **MockMvc** (tagged `spring`): every 4c endpoint's 202, 400, 404 and 503, `Prefer: wait`, and `GET /v1/rooms/{room}`.
- **The whole application** starts against `FakeSpeaker`s (seeded by address, ports injected), subscribes, receives
  a NOTIFY and shows it in `/v1/state`; shutdown order.
- **ArchUnit**: the rules above, now non-empty.

## 4d: topology and play

### Grouping (PLAN §5.4)

- **Validation** (enqueue):
  - `group` `{"to"?: key}`: `to` absent → `default-coordinator`. `to` equal to the room → **409 `conflict`**
    (self-join, the request alone shows it). `to` unknown or gone → 400 with `reason: unknown-target`. Absent `to`
    with an unresolved default → 400 with `reason: no-default-coordinator`;
  - `group/toggle` on the default coordinator's own room → 409 (it would be a self-join); an unresolved default →
    400 as above;
  - `ungroup`: no body.
- **`group(to=X)`**, under T write:
  1. `readTopology` (fresh, not the cache);
  2. X's coordinator Y (X gone now → `unknown-resource`, `failedStep: to`);
  3. the room already in Y's group (including the room being Y) → no call, `Succeeded(noop, applied)`;
  4. else `join(room, Y)` (`SetAVTransportURI x-rincon:<Y>` to the room's player);
  5. `readTopology` again; if the room isn't in Y's group, one more read after 500 ms (through `Waiter`), then
     `conflict` with `reason: regroup-mismatch` if it still isn't;
  6. `RoomStates.applyTopology` with that read, so `updateReported` runs for every affected room before success
     (PLAN §5.4a "Result");
  7. `Succeeded(applied = the room's grouping from the read)`, which reports the coordinator it really joined.
- **`ungroup`**: the same shape with `leave(room)` (`BecomeCoordinatorOfStandaloneGroup`); a room already alone is
  a noop. If the room was the coordinator, Sonos hands playback to another member and the leaver goes quiet
  (PLAN §5.4).
- **`group/toggle`**: decides from `before` (the frozen `desired`, else `reported`), as the spec's `desired` does;
  with `before` null, from the fresh read. Then it runs as `ungroup` or `group(to=default)`.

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
  4. if `volume` is given: `setVolume(room, min(volume, cap(room)))` for each room of G, in key order, while each is
     still where it is (O12) (`failedStep: volume/<room>`). No V is taken: T write already excludes every volume
     writer (PLAN §3.3);
  5. if `members` is given, regroup so that R's group is exactly G **with R as coordinator**: first, if R isn't a
     coordinator, `leave(R)`; then `leave(m)` for each member of R's group not in G; then `join(m, R)` for each room
     of G not yet in R's group, all in key order (`failedStep: group/<room>`). A listed room that was another group's
     coordinator leaves that group as in PLAN §5.4;
  6. `readTopology` again, and verify (as `group` step 5, `failedStep: regroup`);
  7. `RoomStates.applyTopology`, and `clearSettling` on every room whose group or volume changed (PLAN §5.4a);
  8. **downgrade** T to read (rule 3), then take C(R if `members` was given, else R's coordinator from the read);
  9. play (below), release C, release T.
- **Partial failure** is reported, not rolled back (PLAN §5.4a, AGENTS): the problem's `failedStep` says how far it
  got.
- **Order evidence**: the call log in tests shows every `SetVolume` before the first `join`, the re-read before the
  downgrade, and `SetAVTransportURI` after it.

### Favourites (PLAN §5.5)

- **Enqueue**: the alias must be in the cache's keys, else 404 `unknown-resource` and one coalesced refresh.
- **At play time** the executor (under C) browses `FV:2` fresh on the coordinator and finds the favourite **by its
  id** (the item id's hash), not by name (interpretation 8): a rename in the Sonos app then doesn't break a pinned
  alias. Gone → `unknown-resource` and a cache refresh.
- **`FavouriteRouting`** (`upnp`, pure) decides from the `res` URI's scheme, always on the coordinator:
  - **direct**: `x-sonosapi-stream:`, `x-sonosapi-radio:`, `x-sonosapi-hls:`, `x-rincon-mp3radio:`, `aac:`,
    `hls-radio:` → `SetAVTransportURI(uri, resMD)`, `Play`;
  - **through the queue**: `x-rincon-cpcontainer:`, `x-rincon-playlist:`, `file:///jffs/settings/savedqueues.rsq#N`,
    and single tracks (`x-sonos-http:`, `x-sonos-spotify:`, `x-file-cifs:` and other item URIs) →
    `AddURIToQueue(uri, resMD, DesiredFirstTrackNumberEnqueued=0, EnqueueAsNext=1)` → `FirstTrackNumberEnqueued` N
    → `SetAVTransportURI(x-rincon-queue:<coordinator>#0, "")` → `Seek(TRACK_NR, N)` → `Play`. The queue is not
    wiped;
  - **no `res`** (spike C3): if the `r:resMD` class is a container, the **provisional** route is through the queue
    with `x-rincon-cpcontainer:<resMD item id>` and the resMD as metadata (the form other Sonos libraries use for
    music-service containers); 4e checks it on the owner's no-`res` favourites, and 4f fixes or removes it.
    Anything else with no `res` → `conflict` with `reason: no-playable-uri`, naming the alias. **An empty URI is
    never sent**;
  - an unknown scheme → `conflict`, `reason: no-playable-uri`.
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
  `to` gone at run time; the mismatch re-read and `regroup-mismatch`; `ungroup` of a coordinator and of a member;
  alone → noop; `group/toggle` both ways, from `desired`, from `reported` and with `before` null; every affected
  room's state updated before the outcome (the `RoomStates` record is checked when `Prefer: wait` returns).
- **Supersession** with the platform's planner: `group`, favourite, `ungroup` all run in order and the favourite
  plays on the group's coordinator (PLAN §3.3); `group`, `group/toggle`, `ungroup` leaves only `ungroup`; a queued
  `group` and a `set-volume` both run, group first.
- **5.4a**: `members` absent, `[]`, and a list; `volume` with and without `members`; every validation case,
  `invalidMembers` sorted; the exact call order (volumes, leaves, joins, re-read, URI, play); a member that was a
  coordinator; partial failure at each step names it; settling cleared on affected rooms.
- **Lock discipline, the write side** (`WriteLockDisciplineTest`):
  1. a `group` waits for an in-flight play (T read) to finish; a nudge that arrives after the `group` queued waits
     for the `group` (the corrected PLAN §3.3 behaviour, pinned);
  2. a play with `volume`: no `group-volume`'s `SetVolume` lands among its `SetVolume`s (write excludes read);
  3. after the downgrade, another room's play on the new group takes T read at once and waits for C, then runs
     after the whole sequence: no call of it lands between the regroup and the first play's `Play`;
  4. two topology commands on two rooms run in the order they reached the write lock;
  5. the stress test of 4c, now with topology commands and plays in the mix.
- **Favourites**: each route from fixtures with exact calls; the queue path's `Seek` uses the returned track
  number; matching by id after a rename; gone at play time; the provisional container route; no-`res` broadcast and
  unknown scheme → `no-playable-uri` with no empty URI ever sent (asserted on `FakeSpeaker`'s log); each fault in
  the table with `room` and `favourite`.
- **Streams**: every URL rule; http → mp3radio; https kept; the DIDL round trip; `streamTitle` in state and no
  URI anywhere in state, events, outcomes or logs.
- **AirPlay**: an AirPlay fixture shows `source: airplay`; each command against it is sent and a refusal maps to
  `conflict`.
- **MockMvc** for every 4d endpoint, and `openapi.json` regenerated.

## 4e: operations and the hardware session

Not before the owner is back (Thursday 2026-12-10, evening). Everything that needs `sudo` is the owner's; Claude
runs read-only checks over Tailscale SSH. 4e follows hue's 3d (publish job, `deploy.sh`), which must have merged.

- **Publish and deploy**: the publish job and `scripts/deploy.sh` gain `sonos-service`; compose already has its
  entry (`network_mode: host`, no secret).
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
     (`x-rincon-mp3radio:https://…`, plain `https://…`)?
  4. The coordinator after `group(to=X)` when X is a member of another room's group.
  5. `GetTransportInfo` states seen across play, pause, stop, track change and stream start (`TRANSITIONING`
     included), and how long `TRANSITIONING` lasts.
  6. What a stream **drop** (the server stops), a **user pause** in the Sonos app and a **source switch** in the
     Sonos app each leave in transport state, URI and metadata, so step 9's drop check can be defined (PLAN §5.6).
  7. A coordinator leaving a group: who takes over, and what each room reports.
  8. DIDL titles with `&`, `<` and `]]>` on a real speaker (shown correctly in the Sonos app).
  9. How long T (write and read) and C are held across a play with `members` and `volume` (from the service's
     DEBUG timings), against the 30 s deadline and the 5 s nudge limit.
  10. Household pinning with a second household: only if the owner has one to hand; otherwise a configured unknown
      id is checked to leave every room unresolved.
  11. **No-`res` favourites** (spike C3, PLAN §5.5): capture one Apple Music station's and one "Essentials"
      favourite's `r:resMD` **privately**, try the provisional container route and, if it fails, work out the
      playable form; 4f adds a scrubbed fixture and the route.
  12. Transport sent to a group **member** rather than the coordinator: which fault (the 800 handling).
  13. A favourite's item id after reordering favourites in the Sonos app (is the id stable, so pins hold?).
  14. An unplugged speaker: how long until it leaves `ZoneGroupState` or appears in `VanishedDevices`, and the room
      shows `gone`.
  15. The initial NOTIFY's arrival against the SUBSCRIBE response (does it ever arrive first?), and that the
      callback's token path is used as sent.
  16. `SetVolume` on a fixed-volume output, if any device has one (the fault code for `FIXED_VOLUME`).
  17. **AirPlay, report**: during an AirPlay session from a phone to one room and to a group, what the speakers
      report: transport state, the AVTransport URI form (does `source` show `airplay`?), track metadata, and the
      topology (does the AirPlay group appear as a Sonos group?).
  18. **AirPlay, commands**: during such a session, what `pause`, `play`, `next`, set volume, `group-volume`,
      `group` and `ungroup` do: which succeed, which fault (and with which code), whether a group change ends the
      session, and whether the sender overrides a volume set by the service.

## 4f: hardware follow-ups

A normal Sonnet PR, planned in a short addendum to this file once 4e's results are in: the no-`res` routes with
their scrubbed fixtures, the https stream form, any fault codes that need their own mapping (800 on a member, fixed
volume), the AirPlay behaviour the owner wants (if a command should be refused during AirPlay, that is a product
decision and goes to the owner first), and any parser change the real responses demand. It may be empty.

## Gates and delivery

- **Every gate as it stands**: Checkstyle with its metrics limits; SpotBugs with FindSecBugs; ArchUnit; JaCoCo per
  class (95% lines, 90% branches), 90% of changed lines; PIT at the parent's threshold; Sonar's quality gate on new
  code (duplication included, hence 4.0); OWASP, CodeQL and the linters. No threshold, exclusion or suppression
  changes without the owner. None is planned: the Spring packages fall under the existing `*.api.*` and
  `*.config.*` exclusions.
- **PIT shards** (`ci.yml`'s `mutation-shard` matrix and DEVELOPMENT.md's "PIT shards" table, updated in the PR
  that adds each):

  | Shard | `module` | `extra` | Added in |
  |---|---|---|---|
  | `sonos-service-upnp` | `sonos-service` | `-Dpit.targetClasses=org.gregochr.home.sonos.upnp.* -Dpit.excludedClasses.extra=org.gregochr.home.sonos.upnp.link.*` | 4a |
  | `sonos-service-rest` | `sonos-service` | `-Dpit.excludedClasses.extra=org.gregochr.home.sonos.upnp.*` | 4a |
  | `sonos-service-link` | `sonos-service` | `-Dpit.targetClasses=org.gregochr.home.sonos.upnp.link.*` | 4b |

  Each property holds **one glob**, so nothing depends on whether a list property splits commas. Every class lands
  in exactly one shard. Each PR's description records each shard's CI time; a shard nearing **35 minutes** (of its
  45) is split before the next PR adds to it. Splitting `rest` (into `command` and the others) needs two
  exclusions, so that PR first checks whether `pit.excludedClasses.extra` splits commas; if it doesn't, it adds a
  second property `pit.excludedClasses.extra2` defaulting to the no-such-package glob (a build change, not a gate
  change).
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
2. **One retry when the coordinator changed underneath** (PLAN §3.3, §5.1): fault 800 on a transport call →
   topology re-read under T read → one retry on the new coordinator, else a refusal.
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
   are recovered within 60 s; topology reconciliation every 5 minutes; a player comes back online only on our own
   successful call, never from a NOTIFY; the anchor is the online player with the lowest hashed id. Favourites are
   matched by id at play time, not by name (PLAN §5.5).
9. **The NOTIFY callback carries a random per-SUBSCRIBE token** (PLAN §5.8 refined): NOTIFYs are matched by token
   and SID, which also closes the race in which the initial NOTIFY arrives before the SUBSCRIBE response. Unknown
   token or SID → 412; wrong address → 403; `NT`/`NTS` missing → 400; no free permit → 503; SEQ wraps to 1.
   `eventsSilent` on `household/home`.
10. **The 5.4a sequence**: read, act, re-read under T write; R becomes the coordinator; leaves before joins; one
    verifying re-read; the downgrade then C.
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

## Changes in this PR, outside STEP-4.md

- **PLAN §2:** the sonos-service packages; shared code in `platform-core` (4.0).
- **PLAN §3.1:** `invalidMembers` is a comma-separated string.
- **PLAN §3.3:** readers behind a queued writer (interpretation 1); timed lock waits and the 5 s limit for relative
  commands; the 800 retry; the lock levels.
- **PLAN §4:** the Sonos section rewritten (pins, household id, per-room caps, `favourites-refresh`).
- **PLAN §5.1:** state fields; volume up and down; `group-volume`'s rules; validation of `to`; the failure table
  reference.
- **PLAN §5.2, §5.3:** `LOCATION` port and path; household by hashed id; rooms never unregistered (`gone`).
- **PLAN §5.4a:** the sequence detail.
- **PLAN §5.5:** match by id; the provisional container route.
- **PLAN §5.6:** the URI forms.
- **PLAN §5.7:** the probe, reconciliation, the anchor, the online rules.
- **PLAN §5.8:** the token, the check order and statuses, lanes, SEQ wrap, `eventsSilent`.
- **PLAN §8:** the Sonos PIT shards.
- **PLAN §10 step 4:** split into 4.0 to 4f; the hardware checks gathered, with the two AirPlay checks.
- **PLAN §10 step 8:** the artwork proxy, planned after v1.
- **`config.example.yaml`:** the `home` and `sonos` sections.
- **AGENTS.md:** the rule-1 wording for lock waits, and new deliberate decisions (below).

## Review log

(Empty: the reviews of this plan are recorded here.)
