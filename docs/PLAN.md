# Plan: home-control device services

Status: **v3, revised after the second adversarial review** (2026-12-05). The decided architecture is in
`CLAUDE.md`; this file holds the detail. v1 was reviewed through four lenses (Sonos, Hue, architecture, testing and
operations): 58 findings. v2 was re-reviewed through three (consistency, proportionality, security and operations):
44 findings. An API review of the client-needs additions (2026-12-05: six lenses and a refuter, answers in §11
question 10) then changed the plan in the places it names. "Review log" at the end records what was accepted,
changed or rejected, and the owner's decisions.

## 1. Research notes

- **Companion 5.1.3** (installed on `dockermacmini`, Stream Deck **Mini**: 6 keys, 2×3). `POST
  /api/custom-variable/<name>/value`
  sets a variable (from 2026-12-11 with `Content-Type: application/json` and the value as a JSON string, because
  `text/plain` is trimmed and an empty `text/plain` body is a 400: `#customVariableSetValue`, lines ~568-595 of
  `HttpApi.ts` at v5.1.3, confirmed on the host); an unknown variable gets 404 (`companion/lib/Service/HttpApi.ts` at
  v5.1.3, confirmed on the host). No token. The route belongs to the main "HTTP API" setting, not the "Deprecated
  HTTP API" one, which is off. The admin lock guards only the web UI. Companion's own expression feedbacks
  re-evaluate on its clock, so `$(internal:time_unix)` works for staleness (spike D1–D3). The 5.1 REST API
  (`/api/v2`) has no custom-variable route yet.
- **Hue CLIP v2** (community OpenHue OpenAPI spec; Signify's docs need a login). Line numbers below refer to that
  spec.
  - Scene recall: `PUT /clip/v2/resource/scene/{id}` with `{"recall":{"action":"active"|"static","duration":ms,
    "dimming":{…}}}`. Scene `status.active` is `inactive|static|dynamic_palette`, and is pushed in events.
  - Groups: rooms and zones each own a `grouped_light`. `on` is true if any light in it is on; `dimming` is the
    average of the lights that are on; colour temperature is empty on GET.
  - All-off: the `grouped_light` in `bridge_home.services` (id_v1 `/groups/0`).
  - Events: `GET /eventstream/clip/v2` (SSE). Partial deltas of type add/update/delete/error, batched about once a
    second, no persistent buffer and no "you missed events" signal.
  - Rate limits: Signify's guidance (from memory) is about 10 light commands/s and about 1 group command/s per
    bridge. Measured in step 1c on one zone, the bridge answered 200 to every command up to 2/s, with no 429. But
    it merges events to about one `grouped_light` event per second, so above 1/s some commands get no event of
    their own. The final state was always right.
  - Events (step 1c): a light change arrives as a `light` event, then a `grouped_light` event about 1 s later.
  - TLS (step 1c, BSB002 firmware 1978753000): the bridge sends **only the leaf**, issued by the legacy
    `CN=root-bridge, O=Philips Hue`. The leaf has **no SAN**, and its CN is the bridge ID (lowercase).
- **Sonos local API.** SOAP over HTTP on port 1400 and GENA events. No maintained Java library exists, and
  `sonos-java-client` uses the cloud API, so the client is written here.
  - **Sonos can switch it off.** The Sonos app has *Connection Security* settings: **UPnP** (default on),
    **Authentication** for LAN integrations (default off) and **Guest Access** (default on)
    ([Sonos support](https://support.sonos.com/en-us/article/adjust-connection-security-settings)). Advisory
    [SSA-2025-0002](https://www.sonos.com/en-ae/security-advisory-2025-0002) (2025-08-25) recommends turning UPnP
    off, because a LAN device can subscribe to events and read music-service tokens. Community reports (unverified)
    describe a gradual move to a partner-only LAN API on port 1443. So: the UPnP client sits behind an interface,
    a disabled API is a distinct health state, and nothing logs raw speaker payloads.
- **hue-java-client** (`~/IdeaProjects/hue-java-client`) is a reference for URL shapes, the room→grouped_light
  lookup and DTO shapes, not code to copy: it trusts every certificate, turns every error into `false`/`null`, has
  no timeouts, uses legacy units and Jackson 2, and would not pass this repo's gates. Its uncommitted local work
  (rooms, on/off, brightness) should be committed in its own repo for CineLight; this project does not touch it.

## 2. Modules

```
pom.xml                         parent: Java 25, Spring Boot 4.1, every gate
build-config/                   Checkstyle, SpotBugs, Dependency-Check suppressions
platform-core/                  Spring-free: identity, problems, command queue and outcomes, state store, event log, codec, Clock/Scheduler seams, liveness, watchdog
platform-spring-boot-starter/   @AutoConfiguration: problem JSON, /v1 state, events and commands endpoints, client-id filter, health
platform-client/                Spring-free: follow/ (the event-stream follower); its test jar holds the fake event server (STEP-13 13a.2, ADR-0046)
sonos-service/                  device/ (the SonosTransport seam) upnp/ upnp.link/ (Spring-free UPnP client) room/ command/ api/ config/ (STEP-4)
hue-service/                    bridge/ (Spring-free CLIP v2 client) catalogue/ command/ api/ config/ (STEP-3)
deck-adapter/                   events/ deck/ companion/ api/ config/ (STEP-5)
admin-app/                      settings/ read/ client/ view/ api/ config/ (STEP-8): read-only pages, loopback only
music-service/                  library/ apple/ provider/ api/ config/ (STEP-12B): the owner's list, port 8785, no device
history/                        store/ (STEP-13, ADR-0044): the event history's SQLite store; no app yet
pacts/                          committed Pact files (written by consumers, verified by providers)
companion/                      exported Companion config and the generated variable list
docs/                           PLAN.md, SETUP.md, API.md, DEVELOPMENT.md
```

Step 12.3 adds `music-service` as a fifth process: a service that owns a source of things to play rather than a
device, with the shared shape, no commands and no calls to other services (STEP-12B, ADR-0041). It joins
`compose.yaml` in 12.3b.2. Its one outside call is Apple's public search and lookup, within Apple's limit, from the
`apple` package alone (12.3c.1, ADR-0042). It serves no artwork: step 12.3c.2 is not built (decided 2026-12-27; the
owner can reopen it), and a room's picture still comes from the speaker, through sonos-service.

`ResourceKey` moves from `platform-common` to `platform-core` (the module is renamed in step 1b).

**Three processes, kept deliberately** (owner, 2026-12-05). The proportionality review proposed one Spring Boot app
with the same modules. The owner kept three services: each client talks to the real service boundaries from the
start, and the cross-process cost (SSE resume, Pact, three health-gated containers) is accepted. Step 8 adds
`admin-app` as a fourth process: a client like deck-adapter, never a device service (STEP-8, ADR-0029).

**What goes in platform modules:** only what at least two modules use, with no device-domain types and no
per-service DTOs. The modules use separate packages: `org.gregochr.home.platform.core` (platform-core) and
`org.gregochr.home.platform.web` (the starter). ArchUnit enforces an allow-list:
- platform-core: `org.gregochr.home.platform.core..`, `java..`, `org.slf4j..`, `tools.jackson..` and
  `com.fasterxml.jackson.annotation..` (Boot 4 uses Jackson 3);
- the starter: all of those, plus `org.gregochr.home.platform..`, `org.springframework..` and `jakarta.servlet..`.

Services never depend on each other; clients never share a service's DTO classes.

Step 4 (STEP-4, PR 4.0) moves what hue-service and sonos-service share into `platform-core`: the deadline-bounded
HTTP exchange and capped body subscriber (`…platform.core.http`), the `Waiter` seam, key derivation, hashed ids and
pin checks (`…platform.core.naming`), and `TestPatience` into the test fixtures. Sonar's duplication gate would
fail copies.

Step 8 (STEP-8) adds three more, each with two users: `…platform.core.media.ImageType` (an image's type and
dimensions read from its header, never decoded; sonos-service's art fetch and admin-app's relay, 8.0);
`…platform.core.json` (tolerant field getters and a mapper with bounded length and depth, moved from deck-adapter's
`events` for admin-app's readers, 8a); and `…platform.core.http.BaseUrl` (the service-URL check, moved from
deck-adapter, 8a). `media` and `json` are layers no other platform-core layer may use.
Step 12.1a adds `…platform.core.media.MusicItem` and `ShareLink` (a music service's item and share link), for
sonos-service, deck-adapter (12.2, which checks the item it is sent against the patterns) and, next, the music
service.

## 3. The shared API shape (platform modules)

Every device service exposes the same shape, so heating, a doorbell or an Apple Home bridge add resource kinds,
not new conventions.

### 3.1 Resources and versioning

- Resources are `/v1/{kind}/{key}`: `rooms/lounge`, `zones/cinema`, `bridge/home`, later `thermostats/hall`. (Hue
  scenes are catalogue entries addressed as `/v1/scenes/{key}/recall`, not resources with state: STEP-3.)
  Keys are `ResourceKey`s. A key follows the device's name by default, so a rename in the Sonos or Hue app changes
  it, and the service logs that. A key that clients rely on (a HomeKit accessory, a deck button, CineLight) is
  **pinned** in a config override to the resource's hashed `id` (below; Hue: STEP-3), and a pinned key survives any
  rename. Nothing is persisted at run
  time. Each resource's `reported` carries an opaque `id` (a truncated SHA-256 of the device's own id, never the raw
  RINCON or Hue UUID, 3.5), so a client can tell a rename from a different device.
- **A resource's identity includes its service.** `rooms/lounge` exists in both Sonos and Hue, so the identity is
  `{service}:{kind}/{key}` (`hue:rooms/lounge`). Paths don't need it (each service has its own host and port), but
  the event envelope, state and anything that merges services (a HomeKit bridge, a combined dashboard) use the full
  identity. Each service's name (`sonos`, `hue`) is a `ResourceKey` set in its configuration class, not config.
- Actions are always `/{kind}/{key}/{action}`, including scene recall (`/v1/scenes/{scene}/recall`) and all-off
  (`POST /v1/bridge/home/all-off`, on the `bridge/home` resource).
- **One bridge or household per service instance.** A second bridge or household would be a second instance of the
  service with its own configuration; nothing in v1 shares one process between two. **Services don't correlate
  rooms across services**: `rooms/lounge` in Sonos and in Hue are unrelated resources, and a client that combines
  them (the deck, a HomeKit bridge) keeps its own mapping.
- `/v1/state`, `/v1/events`, `/v1/catalogue`, `/v1/commands`, `/v1/commands/{id}` and every command are versioned.
  `/actuator/health` (liveness and
  readiness groups) is not. A breaking change means `/v2` beside `/v1`.
- Errors are RFC 9457 problem JSON everywhere, with a `type` per error: `unknown-resource` (404),
  `device-offline` (503), `queue-full` (429), `conflict` (409, e.g. a room joining its own group, volume on a
  fixed-volume player), `invalid-request` (400), `api-disabled` (503, e.g. Sonos UPnP off), `stale` (409, a
  command dropped as stale, returned only under `Prefer: wait`), `rate-limited` (503, the bridge kept answering
  429), `forbidden-origin` (403), `not-found` (404, an unknown path or command ID), `method-not-allowed` (405),
  `not-acceptable` (406), `unsupported-media-type` (415), `shutting-down` (503), `subscriber-limit` (503, the 33rd
  `/v1/events` subscriber, or the 9th from one remote address), `busy` (503, the Sonos art endpoints are already
  fetching as much as they allow, 5.1, step 8, or music-service's search did not get its turn), `source-unavailable`
  (503, an outside source gave no usable answer or is not set up; step 12.3c.1), `payload-too-large` (413), `device-error` (502, the
  device answered with a fault we can't map to a better type), `device-timeout` (504, it didn't answer in time) and
  `internal` (500, never with a stack trace or exception message). A failed command's problem may carry the extension
  `failedStep` (which step of a multi-step command failed, such as `set-volume` or `light/<key>`) and `reason` (a
  machine-readable cause within the type, such as `no-snapshot`), and a 400 for bad `members` carries `invalidMembers`
  (the unknown keys, sorted and comma-separated: problem extensions are strings; STEP-4). The `type` URI is
  `urn:home-control:problem:<slug>`: it's stable and resolves nowhere, which RFC 9457 allows.
- Which errors are **rejected at enqueue** (synchronously, instead of a 202): 400, 404, 429 (queue full), 503 when
  the device is already known offline or the API disabled, and 409 only where the request alone shows the conflict
  (self-join). Everything the device decides (a fixed-volume player, next on radio) is a `failed` outcome with
  `conflict`, never a synchronous 409.
- **Conventions.** `PUT` sets one property of a resource's desired state and is idempotent; `POST` performs an
  action. Units and types: `volume` is an integer 0 to 100; `brightness` is a decimal percentage with two decimal
  places; `mirek` is an integer; `transitionMs` is an integer in milliseconds. A `POST` that takes an optional body
  also accepts **no body and no `Content-Type`**, which is what Companion's Generic HTTP module sends (step 5
  checks it). An empty body (`Content-Length: 0`) counts as no body whatever its `Content-Type`, so it never gets
  415 (STEP-5, 5.1): an optional body is absent, and a required one is 400 `invalid-request`. 429 and 503 carry
  `Retry-After` in seconds. Request bodies are limited to 16 KB (413
  `payload-too-large`), Jackson's stream constraints are set, `members` has at most 32 entries and `limit` on a
  listing is capped at 200.
- **Tolerant reader, additive change.** Inside `/v1` a change may add fields, event types, statuses, resource kinds
  and problem types. Clients ignore what they don't know. The committed schema is closed on purpose, as the
  producer's own test, and doesn't bind readers. Removing or changing a field's meaning is a `/v2`.
- **No device internals in API output (3.5).** No media or stream URIs, tokens, IP addresses or raw device UUIDs
  appear in any response or event: a resource's `id` is the hash above.

### 3.2 Commands and outcomes

- A command returns **202** with `{"commandId":"…","status":"…"}` and `Location: /v1/commands/{id}`. `status` is the
  command's real status at that moment: `queued`, or a final one when enqueue already settled it (a toggle pair that
  cancels out is `succeeded` with `noop`).
- Outcomes: `succeeded`, `failed` (with a problem), `dropped_stale`, `superseded` (a later command of the same
  family for the same resource replaced it before it ran, or a later play replaced a Sonos pause that had waited; see
  3.3), `merged` (folded into another, e.g. volume steps)
  and `abandoned` (it was running when the
  service shut down and may have been applied, so it is not `dropped_stale`; 3.3). `superseded` and `merged`
  carry `intoCommandId`. Step 9 adds `cancelled` for ramps, with `cancelReason` (`replaced`, `deleted`,
  `overridden`, `all-off`, `external-change`, `paused`, `device-offline` or `resource-gone`) and, where a command
  caused it, `byCommandId`, read beside `intoCommandId`. The field is `cancelReason`, not `reason`, because a failed
  outcome's problem already carries a `reason` in the same JSON (STEP-9 2.3). A toggle pair that cancels out records
  both as `succeeded` with `"noop":true`. Outcomes
  are kept in a TTL ring buffer (10 minutes, 1,000 entries), served at `GET /v1/commands/{id}`, and emitted as
  `command` events. Clients must tolerate outcome values they don't know.
- Every outcome records the caller's `X-Client-Id` (3.5) and its enqueue, start and finish times, and `command`
  events carry them as optional `clientId`, `enqueuedAt`, `startedAt` and `finishedAt`, so a client can pick out
  its own commands (the deck shows `deck_last_error` for its own failures only, 7).
  `GET /v1/commands?resource=&client=&limit=` lists the buffer newest first, for the admin screens' command log
  (step 8) and for debugging; it is never a source of state.
- `Prefer: wait=N` (RFC 7240, N ≤ 10 s) waits for the **final** outcome, on the command endpoint and on
  `GET /v1/commands/{id}` alike. It follows `merged` (the same effect, folded into the survivor) and returns the
  survivor's result. `succeeded` returns 200 with `Preference-Applied: wait`, `failed` returns its problem,
  `dropped_stale` returns 409 `stale`, and `abandoned` returns 503 `shutting-down`. A command **superseded by
  another command** returns 200 with its own `status` (`superseded`), `intoCommandId` and the survivor's
  `finalStatus`, because "your change was replaced" isn't a success of that command. If N passes first, it returns
  the normal 202 without `Preference-Applied`. CineLight and liminal use it; Companion buttons don't.
- **Long-running commands (step 9).** A ramp's command stays `running` for the life of the ramp, which outlives the
  10-minute outcome TTL; the TTL starts at its final outcome. `Prefer: wait` on `POST …/ramp` waits only until the
  ramp has **started** (installed): 202 with `status: "running"`, `Location` and `Preference-Applied: wait`, the one
  202 that carries `Preference-Applied`; a ramp that fails to start returns its problem. `Prefer: wait` on
  `GET /v1/commands/{id}` waits for the final outcome as for any command, and `cancelled` answers 200 with the
  outcome, like `superseded`: being cancelled is not a failure of the request (STEP-9 2.9, ADR-0033).
- 503 at enqueue is a **best-effort fast fail** when the device is already known offline. The authoritative
  failure is the outcome.

### 3.3 Queues

- One bounded queue per **resource key** (16 entries, after merging; full → 429), worked by one virtual thread, so
  commands for a resource run in order.
- **Sonos topology lock.** Each household has a fair `ReentrantReadWriteLock`. Group and ungroup, and a play with
  `members` (5.4a), take it in write mode **only for a fresh `GetZoneGroupState`, the regroup and the synchronous
  re-read** (and, for a play with `volume`, the per-room volume step just before the regroup),
  then take the coordinator lock **while still in write mode** (it is always free then) and downgrade to read
  mode, so no other reader reaches the coordinator between the regroup and the play. Every other command
  that acts on a coordinator takes it in read mode while it resolves the room's coordinator (at run time, never at
  enqueue) and makes its call; that includes the volume commands below, which need the room's current group. A
  topology command re-reads topology with a synchronous `GetZoneGroupState` while it holds
  the lock and never waits for an event, so it can't deadlock. Two rooms in one group therefore can't send
  conflicting transport commands to the coordinator mid-regroup. **Corrected in STEP-4:** with any
  `ReentrantReadWriteLock`, a reader that arrives *after* a writer has queued waits for that writer, which itself
  waits for the readers already in. So a volume nudge arriving while a `group` waits behind a play waits for the rest
  of the play and the regroup. That wait is bounded by the calls' deadlines, and a relative command (one that goes
  stale) waits at most 5 s for the locks it takes **before its first device call**, then fails `device-timeout` with
  `reason: lock-wait` (a pause may use what is left of its 30 s, below); waits after a device call (a retry's lock)
  use the command's deadline. Every lock wait is
  timed, and never barges (no untimed `tryLock()`). Topology commands queued on different rooms run in the order they
  reach the write lock, not the order they were enqueued: the last to run wins (3.7).
- **Per-coordinator lock.** Rooms in one group share a coordinator, and several commands are multi-call sequences
  (a favourite is `AddURIToQueue`, `SetAVTransportURI`, `Seek`, `Play`). So every command that acts on the
  coordinator's transport (play, pause, `playpause`, next, previous, favourite, stream, item) also holds a lock keyed by
  the coordinator's UUID, resolved at run time, for its **whole** sequence. Two rooms' sequences on one coordinator
  then run one after the other, never interleaved, and the later one wins as on the Sonos app. Room-local commands
  (volume up, down and set) don't take it, so a nudge never waits behind a play (unless a topology writer is
  queued, above). These locks order only this service's own writers: someone can regroup in the Sonos app at any
  time, so any refusal at a transport or play step (800, or 701 from a member that just lost its role) is followed,
  still under the read lock, by a direct topology re-read and, if the coordinator changed, one retry on the new
  coordinator (STEP-4).
- **Per-group volume lock.** Volume writes on rooms of one group run on different workers, so two `group-volume`
  commands on rooms A and B of one group could interleave (A=10, A=20, B=20, B=10) and leave mixed volumes. So every
  volume write takes, under the topology read lock, a second lock keyed by the group's coordinator UUID, separate
  from the transport lock: room-local volume (up, down, set) for its one call, `group-volume` for its whole sequence
  over every member. A play with `volume` sets volumes under the topology **write** lock, which already excludes
  them all. Both first supersede any `set-volume` still queued on each member (as Hue's all-off), so an older
  queued intent can't land afterwards. So all volume writes in one group are serialised, the later command wins for
  every room, and a nudge
  still never waits behind a transport sequence. Lock order is always topology lock (read, or write then
  downgraded), then the volume lock or the coordinator lock, never both at once, so nothing can deadlock. STEP-4
  ("The lock layer") gives the full levels (then the state assembler, a queue lock, the state store), enforces each
  rule in code, and shows the order is acyclic. Tests: two
  `group-volume` commands on two rooms of one group, interleaved deterministically through the client fake, leave
  every room at the later value; a room-local set during a `group-volume` lands before or after the whole sequence,
  never inside it. The coordinator is read from a topology that a link thread can change without T (a regroup in the
  Sonos app), so V alone does not order two writers of one room (H5 finding B8). Each room's write is therefore one
  atomic step under W(player), a fair per-player lock at level 3 (T, then C or V, then W, then the state lock): the
  check for a newer write, the device call and the record. W is taken only under T, never twice, never by a link
  thread, and nothing takes V or C while holding it. No volume command gains an outcome from it.
- **The applied ledger (H6c.2).** A command that may be overtaken on the device records what it applied, so an older
  command of the family that gets there late ends `dropped_stale` instead of overwriting it. A command reaches the
  ledger, `clearSettling` and the sweep of older commands through `ExecutionContext.ledger()` (`CommandLedger`), never
  through the queues. Lock contract: `recordApplied` and `newerApplied` are each atomic (a max-merge, never lowered; an
  unknown or expired command is never found stale), and check, device write and record are correct only while the
  caller holds the device lock that serialises every writer of the family on that resource (Sonos: W of the player,
  or T write, which excludes every W). `clearSettling` takes the queue lock itself and may race a report; the queue lock
  serialises them and `desired` is right either way. `supersedeQueued`, `runningBefore` and `await` take at most one
  queue lock at a time, and `await` must be called holding no device lock. The sweep methods are provisional until D13.
- **Hue** queues are keyed by the group a command acts on: a scene recall is queued on its group's resource
  (`zones/cinema`), not on `scenes/movie`; `all-off` is queued on `bridge/home`. All of them then pass one FIFO
  bridge limiter (6.2).
- **Command attributes.** Each command type declares its family (or none), the families it depends on, whether
  it reads state at run time, and whether it goes stale. Staleness and run-time reads are separate attributes:
  `playpause` reads at run time, goes stale after 5 s, has no family, and depends on `grouping`. It reads the
  speaker, not `desired` (below). The full contract
  (`CommandSpec`) is in `docs/STEP-2.md`.
- **Staleness and run-time reads, by command type.** Staleness is measured from enqueue to start.

  | Class | Commands | Rule |
  |---|---|---|
  | Pause | Sonos pause | `dropped_stale` if not started within 30 s; after 5 s it gives way to a later play of its
  group (below) |
  | Relative | transport (play, next, previous), volume up/down, Hue brightness up/down, mute toggle, favourite, stream, item | `dropped_stale`
  if not started within 5 s, so a recovered speaker doesn't replay a burst |
  | Desired state | on, off, light, scene recall, snapshot restore, set volume, mute, unmute, group, ungroup, all-off |
  never stale; `superseded` only by a later command of the **same family** for the same resource |
  | Read at run time | Hue toggle, Hue brightness up/down, `group/toggle` | reads `desired`, else `reported`, when it starts |
  | Read from the device | `playpause`, `mute/toggle` | `playpause` calls `GetTransportInfo` on the coordinator under
  the coordinator lock; `PLAYING` and `TRANSITIONING` count as playing, so a press mid-start pauses. `mute/toggle` calls
  `GetMute` on the room's own player (no household lock) and sets the opposite |

- **A pause is not lost behind a slow speaker** (approved by the owner 2026-12-26,
  [ADR-0039](adr/0039-a-pause-may-wait-and-a-later-play-wins.md)). Every other limit is as it was.
  - A Sonos `pause` goes stale after **30 s**, counted from when it was accepted, and its waits for locks before its
    first device call may use what is left of those 30 s. It is not for ever, so that a speaker back after minutes
    does not fall silent for an old press.
  - Each of a pause's device calls has its full 5 s from when it is made, even past the run's `max-run`, and the
    lock wait of its retry after a refusal has at least 5 s. So a pause that got its lock at the end of its wait is
    not cut short.
  - A pause that has waited **more than 5 s** does not run if a `play`, `playpause`, favourite, stream or item accepted
    after it is for its group: the later wish wins. It ends `superseded` with `intoCommandId` naming the newest
    such command, and nothing is sent. It holds even if the later command then fails or goes stale.
  - What this gives: a pause that has waited more than 5 s is never sent once a later play for its group has been
    accepted before the send. What it does not give: a pause that has waited 5 s or less is sent as before, and one
    already sent cannot be taken back. If its device call, or its retry after a refusal, then holds a later play past
    that play's 5 s, the play is dropped and the music stays paused.
  - "For its group" means that the command's own room, or one of its `members`, is in the pause's group as it is
    when the pause would be sent (the link's topology, or the direct read on a retry). The question is asked with no
    wait left before the send.
  - So that a later play need not wait behind it, a pause's first wait for a lock ends just past 5 s from its
    acceptance, and it then waits in pieces of 1 s, looking again between them. Between pieces it holds no lock, and
    it rejoins the lock's queue at the back.
  - `playpause` is unchanged: it reads the speaker when it runs, so a late one could start music again.

- **Supersession is per family, not per resource.** A family is the part of a resource's state that commands
  replace wholesale:

  | Family | Commands | Resource |
  |---|---|---|
  | Sonos `volume` | set volume | `rooms/{room}` |
  | Sonos `grouping` | group, ungroup, `group/toggle` | `rooms/{room}` |
  | Sonos `mute` | mute, unmute, `mute/toggle` | `rooms/{room}` |
  | Hue `lighting` | on, off, toggle, brightness up/down, light, scene recall | the room or zone |
  | Hue `all-off` | all-off | `bridge/home` |

  A queued command is superseded only by a later command of the same family on the same resource that **covers**
  it, **only if no command still queued between them depends on that family's state**, and **only if the later
  command doesn't itself depend on its own family**. Otherwise both run, in order. The last rule came from Codex's
  review of PR #3 and was deferred to step 2: with `group(to=default)` then `group/toggle` queued, the toggle reads
  the grouping that `group` creates, so it must never supersede it. `off` still supersedes a queued toggle, because
  `off` doesn't depend on the lighting state. A superseded command no longer counts as "between", so `group`,
  `group/toggle`, `ungroup` leaves only the `ungroup`.

  **Combining** happens only with the adjacent queued command: volume steps merge into one, which keeps the later
  ID and the earlier enqueue time (Hue brightness steps the same way merge likewise, to at most 100 points; an up and a
  down never do); a pair whose net effect is exactly nothing (a Hue toggle pair) cancels, and both
  are recorded `succeeded` with `noop`. `group/toggle`, `playpause` and mute toggle pairs never cancel: the first two
  because their end state
  can differ from the start, a mute pair because a stale first toggle must not take the second press with it. A Hue
  toggle pair on a **partly lit** room also cancels, although the room is
  unchanged only if it was fully on or fully off: accepted on purpose (AGENTS). The 16-entry bound counts queued
  commands only, not the running one, and a 429 leaves
  no outcome or event behind. Nothing ever combines with, supersedes or interrupts the running command.

  **All-off supersedes across queues.** The queues are per group, so all-off on `bridge/home` can't reach a
  `lighting` command queued on a room, and the room would relight after it. So when all-off **starts**, before it
  takes the limiter, its executor calls the platform's `supersedeQueued(resource, family, intoCommandId)` for every
  room and zone, then awaits any older lighting command that was already running on one of them (at most 10 s), and
  only then sends its own call; see STEP-2 2b.1. It takes one
  queue's lock at a time, never two. Each `lighting` command queued and **accepted before** the all-off (by the
  platform's household-wide acceptance sequence) is recorded `superseded` into the all-off. When
  all-off succeeds it calls `clearSettling` on those groups. Lighting commands queued **after** the all-off run
  normally.

  "Covers" means the later command leaves nothing of the earlier one's effect worth keeping. Every command except
  a partial light update replaces its family's state wholesale. A partial light update, `PUT …/light` with only
  some of `on`, `brightness`, `mirek`, sets only those fields:
  - `off` and all-off cover everything in their family, since nothing else matters once the lights are off;
  - a scene recall covers on, `light`, brightness steps and earlier recalls;
  - `on` covers only `on` and `off`;
  - a snapshot restore (6.6) covers nothing; off, all-off and a scene recall cover a restore;
  - a partial `light` covers only earlier `light` commands whose fields it fully includes, and, when it sets
    `brightness`, brightness steps (10). It never covers a scene
    recall: brightness after a scene runs after the scene, so the scene's colours stay.
  - Sonos set volume, group and ungroup replace their family's state wholesale, so each covers its own family.
    `mute` and `unmute` cover every earlier mute, unmute or mute toggle of the room; a mute toggle covers nothing. These
    commands
  depend on a family:

  | Family | Depended on by |
  |---|---|
  | Sonos `grouping` | every coordinator command: transport, `playpause`, favourite, stream, item, and `group/toggle` |
  | Sonos `volume` | volume up and down (relative to the current volume) |
  | Sonos `mute` | `mute/toggle` (it flips the mute it reads) |
  | Hue `lighting` | toggle and brightness up/down (read the current on state); snapshot (6.6) |
  | Hue `all-off` | nothing |

  So `group(to=kitchen)`, favourite, `ungroup` all run in that order, and the favourite plays on the kitchen
  coordinator. With no favourite between them, the `ungroup` would supersede the `group`. Commands of different
  families never supersede each other and keep their queue order: a queued `group` followed by a set volume both
  run, group first. The same rule limits the Hue limiter's merging (6.2): pending commands merge only across a run
  with nothing between them that depends on the group's state. Relative commands have no family and are never superseded
  (they can only be
  `merged`, as volume steps, or `dropped_stale`). `desired` is likewise held per family, so a pending volume never
  hides a pending group change.
- When a command fails, `desired` for its family is recomputed from that family's commands still queued (or
  cleared if none are).
- **Volume cap:** every Sonos volume command clamps to `sonos.max-volume` (default 60, optional per room), and
  when several rooms are set to one value each is capped at its **own** maximum. A clamped command still succeeds
  and the clamp is logged, so a bug, retry or replay can never take a bedroom to 100. `reported` volume always shows
  the truth, so a client sees the clamp, and the catalogue lists each room's effective cap.
- **Timeouts** on every device call: connect 2 s, request 5 s (configurable). A timeout fails that command with
  `device-timeout` and marks the device suspect (see 3.6). The request timeout is an **overall deadline for the
  call, body included**, not a per-read timeout, so a peer that trickles a body can't hold a worker. The same
  applies to every Companion push (7). A test uses a stalling fake.
- **Execution deadline.** Each command gets a deadline (`max-run`, default 30 s), a monotonic `Deadline` on the
  platform's ticker (`ExecutionContext.runDeadline()`), so a step of the wall clock never lengthens or cuts it.
  Executors pass it to timed waits on locks and the Hue limiter and to device calls, and fail the command when it
  passes, so a busy coordinator fails one command instead of wedging a queue. `max-run` is a liveness signal only: the
  platform never interrupts a running
  command.
- **Shutdown** (`stop_grace_period: 20s` in compose; Spring's per-phase timeout is 5 s):
  1. stop accepting commands (503 `shutting-down`);
  2. drain with an 8 s deadline;
  3. record undrained commands as `dropped_stale`, and one still running at the deadline as `abandoned` (it may have
     been applied);
  4. complete pending `Prefer: wait` responses and close event streams (before the web server's graceful phase,
     which would otherwise wait on them);
  5. unsubscribe from devices.

  `sonos-service` with rooms on the radio relay first waits, at most 2 s, for relay addresses already being sent,
  and queues the reload that hands each room back to its station; those run within the drain of step 2, and the relay
  port is closed after it (`docs/STEP-11.md` 3.5).

### 3.4 State and events

- State is per resource: `{"reported":{…},"desired":{"<family>":…}|null,"pendingCommandId":"…"|null,
  "ramp":{…}|null}` (`ramp` from step 9, below).
  `reported` comes from the device. `desired` is the optimistic intent per family, from queued and running
  commands **and from settling**. A family's value uses the reported field names (`{"volume":30}`), and
  `docs/API.md` lists each family. Run-time-read commands use `desired` if present, else `reported` (3.3), so two
  quick presses don't both read a stale "off". A running command reads the value frozen when it started, never one
  that changes under it.
- **The `ramp` member (step 9).** `ResourceState` gains a fourth member, `ramp`: platform-owned, additive, and in the
  schema **required and nullable**, like `desired` (always present, `null` with no ramp). It holds the active ramp's
  `commandId`, `rampKey`, `curve`, the **resolved** `from` and `mirekFrom`, `to`, `mirekTo`, `durationMs`, `startAt`,
  `endAt`, `thenOff`, `state` (`scheduled`, `running` or `ending`), `failures` (consecutive failed points) and
  `lastProblem` (the last failed point's problem type and `failedStep`, or null). It is computed only when the
  resource's queue publishes its view, and a device report carries it through unchanged. Ramp points leave `desired`
  and `pendingCommandId` alone, and the ramp command's `desired` is the value before it, so `reported` glides and a
  30-minute fade never shows as pending. The member is removed at the ramp command's outcome event (STEP-9 2.7;
  ADR-0004, amended 2026-12-15).
- **Reserved members of `reported` (H5 D1, D2; `unknown` ADR-0045).** Three members mean the same in every service, so a client reads them
  with no per-service rule. **`online`** means "commands to this resource's own device can work". Each service folds
  every veto it knows into it (Sonos: the speaker answers and does not refuse the service, so `apiDisabled` is folded
  in; Hue: the event stream has caught up, a catalogue is built, the bridge's identity verified and the app key
  accepted, so `tlsFailed` and `keyRejected` are folded in), and the specific flags stay beside it as diagnostics.
  The 503 at enqueue (`AvailabilityCheck`) follows the same rule, as Sonos's reads the reported `online` and Hue's
  reads the same live flags. It is not one guarantee: a command that also needs another resource (a Sonos transport,
  favourite, stream or item command needs the group's coordinator, and `members` names other rooms) can get 503 for that
  resource while this one reports `online: true`. **`gone: true`** means "left, commands get 404"; the state is then
  `GoneState` (`id`, `online: false`, `gone: true`, from `platform-core`) and a live state omits `gone`, which reads
  as not gone. The **service-status resource** is `<statusKind>/home` (`bridge/home` for Hue, `household/home` for
  Sonos); every service has exactly one, and the kinds stay `bridge` and `household`. `home` is not a reserved key
  (decided 2026-12-10, since reserving it would rename a real "Home" room): a room named "Home" is `rooms/home`
  beside the status resource, so a client identifies the status resource by its kind as well as its key. A state
  record that reports `online` implements `ReportsOnline`. ADR-0004, amended 2026-12-10. The third is **`unknown`**,
  below.
- **A service says what it does not know; null means empty** ([ADR-0045](adr/0045-a-service-says-what-it-does-not-know.md)).
  A third member of `reported` with one meaning everywhere: **`unknown`**, the sorted names of the members the service
  does not know, left out when there are none. A named member shows what it would otherwise and is not stood by;
  every other member is said, null and missing included. A member is known only while its source is heard without a
  break (ADR-0045). A new device service follows it, with `platform-core`'s `Unknown`.
- **Settling.** A device reports a change after the command succeeds (Hue about 1 s later, spike B6). So a
  succeeded command's result stays in `desired` until the service says the report matches it (allowing for
  rounding), or 3 s pass, or a later dependent command succeeds. `desired` can therefore be non-null while
  `pendingCommandId` is null. The cost, accepted: an outside change (from the Hue app) is hidden for up to 3 s
  after one of ours. A failed command never settles. **A command that only carries state over (step 10):**
  `CommandSpec.carriesOver(before)`, true for a Hue brightness step except up from off. On success, a settling value of
  its family that still exists takes the command's target and keeps its own timer; none is created where there was
  none, and the step's own `dependsOn` does not clear it.
  **Per-spec settle (H5 D13, step 9):** a command may give its
  own settle timeout (`CommandSpec.settleTimeout()`, empty meaning the queue's 3 s); a Hue command that carries a
  transition waits `min(transitionMs + 3 s, 60 s)`, so a long transition doesn't drop `desired` after 3 s (the value
  is final only after the step 9 mid-transition read probe).
- **Publish order.** Every service that keeps a catalogue publishes a change, through the platform's `DeviceReports`,
  under the service's one publication lock (Sonos `StateLock`, Hue's `CatalogueService` monitor), in this order, so
  no reader sees a resource named before its state exists: new resources are registered, then the live resources'
  states, then the
  catalogue, then the gone resources' states and the home resource, then the `catalogue-changed` occurrence. A
  resource the catalogue lists therefore always has a live, non-gone state, and a client that reacts to the
  occurrence finds both. The catalogue's body is served from one immutable publication of the catalogue and what
  it was built from, read once, so it is never a join of two moments.
- **Event envelope**, defined once in `platform-core`:
  `{"type":"snapshot|state|occurrence|command","service":"hue","resource":"rooms/lounge","seq":n,"epoch":"…",
  "ts":"…","data":{…}}`.
  - `snapshot` carries every resource's state; it opens each stream and has its own `seq`.
  - `state` carries the full state of one resource (never a delta), so events can be merged and a resync is
    trivial.
  - `occurrence` is something that happened and must not be merged (a doorbell ring, later). The first use is
    `catalogue-changed`, on `bridge/home` (Hue) and `household/home` (Sonos), emitted when discovery adds, removes
    or renames a room, zone, scene or favourite, so a client re-reads `GET /v1/catalogue`.
  - `command` carries an outcome.
  - `seq` increases per service; `epoch` changes when the service restarts. Every event of every type gets its
    `seq` and enters the ring buffer under the state-store lock, so `seq` order is delivery order. Ordering is
    guaranteed per service only; clients never need cross-service ordering.
- `GET /v1/events` (SSE; needs an `X-Client-Id`, see 3.5):
  - The subscriber is registered and the snapshot taken under the state-store lock, so no change falls between
    them. The stream opens with one `snapshot` event (all resources, with its `seq`), then events with higher
    `seq`.
  - Every event has `id: <epoch>-<seq>`. Events are kept in a 1,000-event ring buffer. A `Last-Event-ID` is replayed
    from the buffer only if **both** its epoch is the current one **and** its `seq` is still inside the buffer (the
    event right after it is the oldest retained one or newer), so nothing in between has been evicted. Otherwise,
    including a malformed ID or a `seq` ahead of the service, a fresh snapshot is sent. A partial replay is never
    sent. A test resumes from just inside and just outside the window.
  - Each subscriber has its own sender on a virtual thread and **one** ordered queue (256 entries). A new `state`
    event removes that resource's pending `state` event, if any, and is appended at the tail; other types are only
    appended. A full queue or a subscriber stalled for 30 s is disconnected, and it gets a fresh snapshot on
    reconnect. At most 32 subscribers, and 8 from one remote address. `SseEmitter` with no timeout; a comment heartbeat,
    followed by a comment saying the time it was queued (`:ts <time>`, ADR-0008),
    when the stream opens (behind the snapshot or replay, so the headers go out even when nothing was missed) and
    every 15 s.
- A `state` event is emitted only when the resource's state actually changes, with one exception: a resource's
  first appearance is always announced, even as an empty state, so a client that is already following the stream
  learns of a resource registered after it subscribed, and a resumed replay includes it. Sonos repeats AVTransport
  metadata every 10 s while a radio stream plays (spike C4). An update that leaves the derived state equal to the
  stored state of a resource already seen changes nothing and emits nothing. A test feeds the same NOTIFY twice.
- Text that came from a device (track, artist, names) is stripped of control characters and Companion `$(`
  sequences and cut to length before it enters state.
- The JSON Schema for the envelope (all four types) is committed in `platform-core` and tested against.

### 3.5 Clients and the LAN

No auth in v1. The boundary is the network (below). One platform filter covers every path except
`/actuator/health` and its probes, so it's deny by default, and that's where a token check slots in later.

- **`X-Client-Id`** (e.g. `deck`, `cinelight`) is logged on every request with the remote address, and `unknown` when
  absent. It is optional, so curl works for debugging, **except on `GET /v1/events`**, where it is required (400
  `invalid-request` without a valid one, before a slot is taken): the custom header makes a browser preflight, and
  the preflight's `Origin` is refused, so a web page cannot hold subscriber slots with a no-cors GET. `HEAD
  /v1/events` answers 200 without opening a stream. It is a label, **never an input to authorization**: any
  client can send any value (AGENTS).
- **No browsers, and a Host check.** No v1 client is a browser, so any request carrying an `Origin` header,
  including `Origin: null`, gets 403 `forbidden-origin`. That stops cross-site POSTs and DNS-rebinding POSTs (the
  rebinding page sends its own origin). It does **not** stop a rebinding page's `GET`s: a same-origin `GET` carries
  no `Origin`, so such a page could read every state and event. So the filter also checks `Host`: it must be an IP
  literal, `localhost`, or a name in `home.allowed-hosts` (4), such as a Tailscale MagicDNS name. A rebinding page's
  `Host` is its own domain, so it gets 403 `forbidden-origin`. The check doesn't track addresses, so a DHCP change
  breaks nothing. This revisits the earlier rejection of a Host allow-list (12).
- **No CORS, ever.** No endpoint sends `Access-Control-Allow-*`; a test asserts a preflight gets none. Adding
  `@CrossOrigin` "for a dashboard" is a design change, not a fix (recorded in `AGENTS.md`).
- **The admin app is the one browser-facing app** (step 8, ADR-0029). The browser talks only to it, on its own
  origin; it reads the services server-side and relays Sonos art, so nothing above changes for the services. Its
  pages carry a CSP with no `script-src`, and the starter's Host and Origin checks apply to it too. Sonos's art
  responses carry `Cross-Origin-Resource-Policy: same-origin`, `X-Content-Type-Options: nosniff` and a sandbox CSP,
  so a LAN page can neither embed nor probe them (ADR-0014, amended 2026-12-11).
- **Nothing replayable leaves the service.** API output never carries media or stream URIs, tokens, IP addresses
  or device UUIDs. Logs may carry IP addresses (the remote address on every request), never URIs, tokens or
  Companion variable values. A log-capture test covers it, as it does the Hue key (8).
- **The NOTIFY listener** is outside this filter: it checks `Host` against the advertise address and accepts only
  the `NOTIFY` method (405 otherwise, including `OPTIONS`).
- **Network boundary** (`docs/SETUP.md`): `ufw` is required, default deny incoming. With `network_mode: host`
  Docker publishes no ports, so ufw rules apply.
  - 8781 and 8782 from the LAN subnet and `tailscale0`;
  - 3400/tcp from the speaker subnet only;
  - 8791/tcp (the radio relay, step 11) from the speaker subnet only. The server itself admits only the known
    speakers' addresses and serves nothing but the stations of favourites (ADR-0037);
  - 8785 (music-service, step 12.3) listens on every interface like 8781 and 8782 and has no ufw rule until a client
    off the box needs it, so ufw is what keeps it off the LAN;
  - 8783 (deck-adapter: `/actuator/health` and `GET /v1/variables`, names and push status, never values) is bound
    to `127.0.0.1` with `server.address`;
  - 8784 (admin-app, step 8) is bound to `127.0.0.1` only, fixed in its `application.yaml` and enforced at startup by
    `BindCheck` (in `platform-core`, run by the opt-in listeners of the starter's `web.bind` package, STEP-13 13b.0), so
    no environment override can put it on the LAN. The owner reaches it through `tailscale serve`
    (tailnet HTTPS, limited by a Tailscale ACL, never Funnel) or an SSH tunnel. It needs no ufw rule, and it has no
    login: the tailnet ACL is its access control (ADR-0022, narrowed 2026-12-11);
  - SSDP: the M-SEARCH socket binds a fixed source port (`sonos.ssdp-port`, default 1905) and only UDP from the LAN
    to that port is allowed (conntrack doesn't match unicast replies to a multicast query). mDNS needs no rule:
    its answers are multicast to 5353 and ufw's stock `before.rules` accepts them (STEP-4M);
  - Companion's 8000 is **bound to `127.0.0.1`**, so deck-adapter reaches it on `127.0.0.1` (never `localhost`,
    which could resolve to `::1`) and the owner reaches its
    web UI through an SSH tunnel or `tailscale serve` (owner change on the box, below);
  - Tailscale ACLs limit who on the tailnet can reach 8781 and 8782.
- **Companion** has no auth by default and can press any button. Its admin password is set, but it guards only the
  web UI, never the HTTP API (spike D2). So the loopback bind is the only thing keeping it off the LAN and the tailnet:
  with 8000 open to the tailnet, a
  browser there could be used to press any button (a confused deputy). Binding Companion to loopback is an **owner
  change on the box** (Companion's network setting), made with the ufw change and written up in `docs/SETUP.md` in
  step 3; ufw still denies 8000 from outside.
- **ufw is installed but inactive** on `dockermacmini` (spike A1). Enabling it is a planned owner change, made
  before step 3's first deploy: SSH and the existing services' rules first, then default deny.

### 3.6 Health

- Liveness and readiness cover **the process only** (queues running, event loops alive). An unplugged speaker or an
  offline bridge never makes a container unhealthy: restarting can't fix it, and it would break health-gated deploys.
- Device reachability is an informational `devices` health component that **always reports UP**, with the detail
  in its body, and is part of state (`online`, plus `api-disabled` for Sonos, on `household/home` and each room). So
  root `/actuator/health` never goes
  DOWN because of a device.
- `management.endpoint.health.probes.enabled=true` (needed outside Kubernetes); `HEALTHCHECK`, the deploy script and
  the alert timer use `/actuator/health/liveness`. Only `health` is exposed under
  `management.endpoints.web.exposure`; nothing that echoes config or environment.
- deck-adapter's health shows Companion and stream status, informational only.
- **Watchdog.** Each service runs an in-process watchdog. If a liveness check (queue workers, event loops, the
  NOTIFY listener, the Hue stream loop) has failed for 60 s, it logs the reason and calls `Runtime.halt(1)`, and
  `restart: unless-stopped` restarts the container with Docker's back-off. This is the self-healing for a wedged
  process; there is no autoheal container (9).
- A device is marked offline on a failed or timed-out command, a failed liveness probe, or a failed subscription
  that can't be re-created; it is marked online again on the next success.

### 3.7 What `docs/API.md` must say

Short statements for clients, kept with the API rather than argued again here:
- A `snapshot` straight after sending `Last-Event-ID` means events were missed: replace local state with it.
- `404` covers an unknown or expired command id and an id from before a restart (the `epoch` changed).
- Desired-state commands (`PUT …/volume`, `on`, `off`, scene recall) are idempotent; don't blindly retry relative
  ones (`volume/up`, `next`, toggles).
- Topology commands for different rooms run in the order they reach the topology lock; the last to run wins.
- A favourite, stream or item play without `members` plays into the room's current group.
- The Sonos coordinator-leave behaviour (5.4) and the 3 s settling blind spot (3.4).

## 4. Configuration

One `config.yaml` (kebab-case, Spring's canonical form), mounted read-only into every container. Each service
binds and validates `home` and its own section, and validates every map key through `ResourceKey`. deck-adapter
can't check `deck.variables` against the other sections; an unknown key there simply never receives events, the
adapter logs it once per epoch, and `GET /v1/variables` on the adapter lists every variable name the section
produces (STEP-5).

> **Superseded in part by the answer to Q3 (§11):** the services discover every room, zone, scene and favourite
> from the devices. The `rooms`, `zones`, `scenes` and `favourites` maps below become optional overrides that pin
> or rename keys; an override pins a key by device id, so it survives a rename (3.1). There is no cross-service room
> registry: services don't correlate rooms (3.1), so the old `home.rooms` map is gone. **Sonos (STEP-4):**
> `sonos.rooms` and `sonos.favourites` are replaced by `sonos.pins` (`rooms`, `favourites`: key → hashed `id` from
> `GET /v1/catalogue`), `sonos.household` is a hashed household id, a `max-volume-per-room` entry replaces
> `max-volume` for its room, and the favourites poll is `sonos.favourites-refresh`. **Hue (STEP-3):** `hue.rooms`,
> `hue.zones` and `hue.scenes` below are replaced by `hue.pins` (`rooms`, `zones`, `scenes`, `lights`: key → the
> resource's hashed `id` from `GET /v1/catalogue`), and the app key is read from `hue.app-key-file` (default
> `/run/secrets/hue.app-key`), not through `configtree`, so no property or environment variable can supply it.

```yaml
home:
  allowed-hosts: []            # Host names accepted besides IP literals and localhost, e.g. a MagicDNS name (3.5)
  shutdown-drain: 8s           # how long shutdown lets the command queues drain (plus at most 2 s joining workers)

sonos:
  server-port: 8781
  event-port: 3400
  ssdp-port: 1905              # fixed M-SEARCH source port, so the firewall can allow the replies
  advertise-ip: ""             # blank: the source address used to reach a speaker (see 5.2)
  mdns: true                   # also find speakers over mDNS (STEP-4M); false turns it off
  mdns-group: 224.0.0.251      # the mDNS group (RFC 6762): link-local multicast, read only when mdns is on
  seed-ips: []                 # rarely needed: speakers (IP literals) to ask if SSDP and mDNS find nothing
  household: ""                # blank: the only household found; else its hashed id from GET /v1/catalogue (5.3)
  relay:                       # radio that survives cut connections (STEP-11, ADR-0037)
    enabled: true
    port: 8791                 # the speakers fetch relayed radio here
  volume-step: 3
  max-volume: 60               # every volume command clamps to this
  max-volume-per-room: {}      # optional: room key -> cap (0-100), replacing max-volume for that room
  default-coordinator: lounge  # a room key
  favourites-refresh: 10m      # fallback poll of the favourites list (5.5)
  pins:                        # optional: pin (or rename) a key to a resource's hashed id from GET /v1/catalogue
    rooms: {}                  # e.g. lounge: "0123456789abcdef"
    favourites: {}             # e.g. radio_one: "fedcba9876543210"

hue:
  server-port: 8782
  bridge-ip: 192.0.2.10
  bridge-id: "001788fffeXXXXXX"
  tls:
    pin-sha256: ""             # optional SPKI SHA-256 pin, for a bridge the bundled CA can't verify
  app-key-file: /run/secrets/hue.app-key   # the compose secret; never in this file or the environment
  brightness-step: 5           # optional: the step of a brightness up/down that names none (1 to 100)
  ramps:
    max-active: 8              # the most ramps that run at once, across every room and zone
  pins:                        # optional: pin (or rename) a key to a resource's hashed id from GET /v1/catalogue
    rooms: {}                  # e.g. guest_room: "0123456789abcdef"
    zones: {}
    scenes: {}
    lights: {}

deck:
  server-port: 8783            # bound to 127.0.0.1
  client-id: deck              # sent as X-Client-Id; picks the deck's own failures for deck_last_error
  companion-url: http://127.0.0.1:8000   # must be loopback (STEP-5)
  sonos-url: http://127.0.0.1:8781
  hue-url: http://127.0.0.1:8782
  resync-period: 60s           # every variable re-pushed from the cache
  sync-period: 15s             # *_sync_ts and deck_sync_ts pushed (5 s to 30 s)
  variables:                   # which resources this deck shows (a Mini has 6 keys); pin these keys in the services
    sonos-rooms: [lounge]
    hue-rooms: [lounge]
    hue-zones: []
    hue-scenes: []             # scene keys are <group key>_<scene key>, e.g. lounge_relax

music:                         # step 12.3 (STEP-12B); every key optional, with these defaults
  server-port: 8785
  file: /music/music.yaml      # the owner's list; a folder mounted read-only
  read-period: 3s              # 1s to 60s; a change is used after two reads alike
  country: gb                  # optional, no default: Apple's store; without it Apple is never called

admin:                         # step 8 (STEP-8); every key optional, with these defaults
  server-port: 8784            # bound to 127.0.0.1, always (server.address is fixed; BindCheck)
  sonos-url: http://127.0.0.1:8781
  hue-url: http://127.0.0.1:8782
  deck-url: http://127.0.0.1:8783    # health only; blank hides the deck card
  music-url: http://127.0.0.1:8785   # step 12.3e: the Music page; blank turns it and the music dot and card off
  refresh: 15s                 # Devices and Commands pages; 5s to 60s, or 0s to turn it off
```

- Each module's `application.yaml` maps `server.port: ${sonos.server-port}` (and so on).
- **admin-app** binds only `home` and `admin`, has no secret mounted and never renders a configuration value.
  Startup fails, naming the property and never the URL, when a URL is not an absolute `http` base URL on an IP
  literal or `localhost` (`BaseUrl`), when `refresh` is neither 0 nor between 5 s and 60 s, or when the bind is not
  loopback. Its client id is the fixed `admin`, not configuration (STEP-8, 8a).
- Only references inside the file stop start-up (an unknown room key; for Hue, a malformed or duplicate pin).
  Names that must match a device (a Hue room, a Sonos favourite) are resolved lazily and retried; an unresolved
  name gives 404 on use and is listed in `unresolved` in the `bridge/home` or `household/home` state, and the
  service still starts with the device offline.
- **The Hue app key** is a compose `secrets:` file (`/opt/home-control/secrets/hue.app-key`, mode 0400, owned by
  uid 10001), given only to hue-service and read directly from `hue.app-key-file` (STEP-3), never as a Spring property.
  It is
  never an environment variable, so `docker inspect` and `/proc/<pid>/environ` don't show it. A log-capture test
  asserts it never appears, even at DEBUG.
- A release may only add **optional** config keys, so the previous image can still start on the new `config.yaml`
  if a deploy rolls back.
- Docker would create a *directory* for a missing `config.yaml`, so compose uses a long-syntax bind with
  `create_host_path: false` and the apps import it with a non-optional `file:`.

## 5. sonos-service

### 5.1 Endpoints (room keys are discovered, 3.1)

| Method and path | Action |
|---|---|
| `POST /v1/rooms/{room}/play`, `/pause`, `/playpause` | Transport on the room's coordinator; `playpause` asks the coordinator (`GetTransportInfo`) under its lock (3.3) |
| `POST /v1/rooms/{room}/next`, `/previous` | On radio and streams the outcome fails with `conflict` (Sonos returns UPnP 701/711) |
| `POST /v1/rooms/{room}/volume/up`, `/volume/down` | That room's own volume (its visible player, never a bonded sub or surround), by `GetVolume` then `SetVolume` (not `SetRelativeVolume`, which can't be capped without overshooting), capped at the room's cap; up never lowers a room already above its cap (STEP-4) |
| `PUT /v1/rooms/{room}/volume` `{"volume":0-100}` | Set that room's volume, capped at `max-volume`; a fixed-volume player fails with `conflict` |
| `POST /v1/rooms/{room}/mute`, `/unmute` | Mute or unmute that room's own player (`SetMute`, channel Master, the player volume commands write); the rest of its group is untouched, there is no group mute. Absolute and idempotent. A play never unmutes (owner-reversible decision, 2026-12-11) |
| `POST /v1/rooms/{room}/mute/toggle` | Mute if the speaker is not muted, else unmute, judged on the speaker when it runs (`GetMute`, then `SetMute`), so N presses flip N times; relative (stale after 5 s), never combines with another toggle |
| `POST /v1/rooms/{room}/group` `{"to":"<room>"}` | Join the *coordinator* of `to`'s group; `to` defaults to `default-coordinator`; synchronous 409 for self-join; an unknown `to` is 400 (`reason: unknown-target`), an unresolved default 400 (`no-default-coordinator`) |
| `POST /v1/rooms/{room}/ungroup` | Leave the group (see 5.4) |
| `POST /v1/rooms/{room}/group/toggle` | Join the default coordinator's group, or leave if already in it; 409 on the default coordinator's own room |
| `POST /v1/rooms/{room}/favourites/{alias}` `{"members"?,"volume"?}` | Play a favourite (see 5.5); `members` and `volume` as for `stream` |
| `POST /v1/rooms/{room}/stream` `{"url":"…","title":"…","members"?,"volume"?}` | Play an http(s) stream URL (for liminal; see 5.6); 400 otherwise. `members` and `volume`: see 5.4a |
| `POST /v1/rooms/{room}/item` `{"item"\|"link","title"?,"shuffle"?,"members"?,"volume"?}` | Play a music service's playlist, album or track, replacing the queue (step 12.1a, `docs/STEP-12.md` §3); `shuffle` sets the play mode and starts on a random track (12.1c, §5); `members` and `volume` as for `stream` |
| `PUT /v1/rooms/{room}/group-volume` `{"volume":0-100}` | Set **every** room in the room's current group to the value with `SetVolume`, each capped at its own maximum; no proportional scaling. Queued on the room; every member's volume settling is cleared and their state refreshed. Fixed-volume members are skipped; a failed member doesn't stop the rest, and the first failure is the outcome (STEP-4) |
| `POST /v1/rooms/{room}/ramp` `{"rampKey","curve","from"?,"to","durationMs","startAt"?,"thenOff"?}` | A curved volume ramp on every room of the room's group, each capped at its own maximum, run by the service (step 9, `docs/STEP-9.md` 2.1); `volume` family; `from` defaults to the addressed room's volume; `thenOff` pauses the coordinator at the end; body required |
| `DELETE /v1/rooms/{room}/ramp` `?rampKey=` | Cancel the room's ramp (`deleted`), synchronously, answering 200 with its outcome; 404 `not-found` with `reason: no-ramp` if there is none; 409 `conflict` with `reason: ramp-ending` once its end pause is committed; skips the 503 and 429 intake checks (step 9) |
| `GET /v1/rooms/{room}` | One room's state |
| `GET /v1/catalogue` | Every discovered room (key, name, model, coordinator, effective volume cap) and favourite (key, name, type: `radio`, `playlist`, `album`, `artist`, `track`, `container` or `other`, and whether it is playable: true when 4d's routing has a way to play it, so a shortcut, a favourite whose metadata cannot be read and one with an unknown scheme are not); each room and favourite also says whether its key came from a pin (`pinned`, step 8.1), and each favourite carries its art id (`art`, or null; step 8.0); for liminal's settings, the admin screens and the deck. Rooms come from the topology cache and favourites from a cached list refreshed on discovery and on a favourites change, so a read never causes speaker traffic; changes emit `catalogue-changed` (3.4) |
| `GET /v1/favourites/{alias}/art` | The favourite's album art, fetched from a speaker or an outside host by the service and served as an image (step 8.0, 8f; below) |
| `GET /v1/rooms/{room}/art` | The art of what the room's group is playing, from its coordinator; a member answers with its coordinator's (step 8.0; below) |

Not in v1, noted for later: seek (and a group mute, `group-mute` beside `group-volume`). Mute, unmute and mute toggle
(per room) moved into v1 by the owner on 2026-12-11, so the deck can have a mute key (H5-REVIEW D30). Setting every room
of a group to one volume moved into v1 for liminal
(2026-12-05, 5.4a). There is no proportional group volume (11, question 10).

Room `reported` state: `online` (false while `apiDisabled` is true), `apiDisabled`, `gone` (only when true: the
player left the household; STEP-4),
`coordinator` (room key), `members` (every room of the group **including this one**, sorted), `playback`
(`PLAYING`/`PAUSED`/`STOPPED`/`TRANSITIONING`/`NO_MEDIA`, mapped from Sonos's `PAUSED_PLAYBACK` and
`NO_MEDIA_PRESENT`), `volume` (that room's own, as the speaker reports it), `muted`, `fixedVolume`, `track`
(`title`, `artist`, `album`; for radio, parsed from `r:streamContent`), `source` (a kind: `queue`, `radio`,
`stream`, `tv`, `linein`, `airplay`, `connect`, `other` or `none`), `favourite` (the alias, when the coordinator
is loaded with a known favourite: matched by its own play, or by the favourite's address with Sonos's rewritten `flags`
and `sn` ignored on `x-sonosapi-*` addresses, and null when two favourites share an address and the service did not
play one), `streamTitle` (the caller's `title`, for a stream started by `stream`; never the URI,
5.6), `item` (`{provider, type, id}` of the music service's item the coordinator is loaded with, or null; read
from the speaker's reported address, so null after a restart until an event carries it; step 12.1b, ADR-0040),
`art` (the art id of what the group is playing, or null; step 8.0, below) and `id` (3.1). STEP-4 moved the
alias and title out of `source` into their own fields. A member's playback, track, source, favourite, item, stream
title and art come from its coordinator.

**Artwork** (step 8.0; `docs/STEP-8.md`, ADR-0030). The art endpoints are permanent `/v1` API for any client (owner,
2026-12-11), and the one place a service fetches something for a client:
- **Art ids.** `art` (in room state and on catalogue favourites) is 16 hex characters: an HMAC-SHA-256 of the art
  reference, truncated to 64 bits, keyed by a random key made at each start (never configured or logged). It changes
  when the art changes, so a client can version an image URL, and it changes on a restart. It is null when there is
  no art or the reference can never be fetched (a path outside the allow-list, or an outside host that
  `sonos.art.outside` does not allow, step 8f). Equal ids raise no
  `state` event. The art URI itself never leaves the service (3.5).
- **Answers.** 200 with the type sniffed from the bytes and `ETag: "<art id>"`; 304 when `If-None-Match` equals the
  current id, with no device fetch, even while the speaker is offline; 404 `unknown-resource` for an unknown room or
  favourite; 404 `not-found` with `reason: no-art` for no art or anything refused; 406 `not-acceptable` when
  `Accept` admits neither JPEG nor PNG; 503 `device-offline`; 502 `device-error` for a speaker's 5xx; 504
  `device-timeout`; and 503 `busy` (new, with `Retry-After: 5`) when no fetch slot is free within 500 ms or 16
  requests are already waiting. Every error is problem JSON whatever the `Accept` (H5 D27, in the starter).
- **Headers.** Room art `Cache-Control: no-cache`, favourite art `private, max-age=300`; every art response carries
  `Cross-Origin-Resource-Policy: same-origin`, `X-Content-Type-Options: nosniff` and
  `Content-Security-Policy: default-src 'none'; sandbox` (ADR-0014, amended 2026-12-11).
- **No SSRF.** Only a speaker-relative path under `/getaa?`, or an `http` URL whose host is a dotted-quad address equal
  to a current player's, on the home subnet and never the tailnet or the host's own address; no redirects, no proxy;
  JPEG or PNG only, checked on the bytes with bounded dimensions (`ImageType`), never decoded; a 1 MiB cap and a 3 s
  deadline. A bounded cache (64 entries, 16 MiB) with single flight, at most 4 fetches at once and 1 per speaker. The
  fetch takes no lock and no queue, so commands still answer 202 while every slot is held. The rules and their tests
  are in STEP-8 8.0.
- **Outside art** (step 8f, ADR-0032, `docs/STEP-8F.md`). Real speakers' art is an `https` URL on a public host, which a
  speaker will not fetch for the service, so the service fetches it itself as a third, separate target kind under its
  own rules: `https` on a named public host only (no IP literal, no port but 443), every resolved address public, off
  the host and off its links (one bad address refuses the name), the connection pinned to the checked address with no
  proxy, TLS with the host name checked, at most one checked redirect (ADR-0034), no revocation check, one deadline over the whole exchange, a 1 MiB
  body. At most 4 lookups and 2 fetches at once (speaker art keeps the rest of the 4 fetch slots), 1 per host and 60 a minute, so a LAN device cannot make it hammer a
  host. The source key is a sealed `Player | Host`, so the cache and the slots never mix the two; outside art asks no
  speaker, so it needs none online. `sonos.art.outside: any | listed | off` (default `any`) and
  `sonos.art.outside-hosts` (`listed` only, exact names) decide whether a reference has an id at all, in room state,
  the catalogue and the endpoints alike (`ArtRules`). Start-up turns outside art off, with one log line naming no host,
  if a JDK setting would let a certificate make it fetch a URL.

Service state (resource `household/home`, the Sonos counterpart of Hue's `bridge/home`): `id` (the hashed
household id, null until chosen), `online` (true while any player is usable: it answers and does not refuse the
service; the household's command check refuses only when every player refuses), `playersFound`, `unresolved` (pins,
the default coordinator, per-room caps or the household that matched nothing), `discovery` (`ssdp`, `mdns`, `seed` or
`none`), `apiDisabled` (any player refuses; a diagnostic that `online` does not fold in) and
`eventsSilent` (a subscription got no NOTIFY: check ufw and `advertise-ip`; 5.7) and `relay` (`on`, `off` or
`unreachable`: the radio relay, step 11; `unreachable` means no speaker could connect to its port). This is where "discovery found 0
players" and an unresolved name show, not in health (3.6).

**Failures** map to problems as in STEP-4's failure table: UPnP 701 and 711 → `conflict` (`not-available`), 714 →
`conflict` (`unplayable`), 800 → `conflict` after the coordinator check (3.3), 402 and other faults →
`device-error`, HTTP 401/403 → `api-disabled`, unreachable → `device-offline`, a timeout → `device-timeout`.

### 5.2 Discovery and addressing

- SSDP M-SEARCH for `urn:schemas-upnp-org:device:ZonePlayer:1`, MX 2, sent three times, from a `MulticastSocket`
  bound to the chosen interface and to the fixed `ssdp-port`; replies are collected until 3.5 s after the first
  send. A household counts only once a TCP `GetHouseholdID` to the reply's `LOCATION` host confirms it, so a
  spoofed reply can't stop the service choosing (STEP-4).
- **mDNS runs beside SSDP** (STEP-4M, ADR-0031): a query for `_sonos._tcp.local` from a per-round IPv4 channel
  bound to the mDNS group on 5353 and joined on the LAN interface, answered by multicast. A hand-written strict
  parser reads at most 64 candidate packets of at most 1,024 read; one claim per packet, from sources on the
  interface's own prefix, through the same `LOCATION` and household checks as SSDP, then confirmed over TCP once
  per address. Dropped packets are counted under their check's name and never logged. `sonos.mdns: false` turns it
  off.
- **The local address** is the source address of a UDP `connect()` to a known speaker (or the SSDP group). Loopback,
  Docker bridges (172.16.0.0/12) and Tailscale (100.64.0.0/10) are refused unless `advertise-ip` names one. The
  choice is logged at start-up and unit-tested.
- Any one reachable speaker is enough: discovery (or a `seed-ips` entry) is followed by `GetZoneGroupState`,
  which lists every player and its address. This repeats on every topology event, so DHCP address changes are
  picked up.
- An SSDP reply is accepted only if its `LOCATION` is `http://<host>:1400/xml/device_description.xml` and `<host>`
  equals the packet's source address, so one spoofed packet can't point the service at an arbitrary address. Every
  `Location` in `ZoneGroupState` must be an IPv4 literal on port 1400 too: the service only ever connects to speaker
  addresses (STEP-4). In both, loopback, 0.0.0.0/8, link-local, multicast, broadcast and the service's own
  address are rejected.
- A dropped SSDP reply is counted under the name of the first check it failed, never logged: `STATUS`,
  `LOCATION_MISSING`, `LOCATION_SCHEME`, `LOCATION_HOST`, `LOCATION_PORT_FORM`, `LOCATION_PATH` (the `LOCATION` parts,
  in
  that order), `SOURCE`, `PORT`, `ENDPOINT`, `USN`, `HOUSEHOLD`, `UNREADABLE`.
- The host firewall rules are in 3.5. `household/home` reports `playersFound: 0` (5.1).

### 5.3 Topology

- Rooms are visible `ZoneGroupMember`s. Members with `Invisible="1"` (stereo-pair secondaries, subs, surrounds)
  and `<Satellite>` children are not rooms. Internally a room is keyed by player UUID.
- Players are filtered by household (`household`, a hashed household id from `GET /v1/catalogue`, or the only one
  found). Two rooms whose names derive the same key, or several households found with `household` blank, leave the
  affected rooms unresolved (logged, listed in `household/home`'s `unresolved`, 404 on use); the service still starts
  (4: only references inside the file stop start-up). **The household is fixed for the life of the process once
  chosen**: a second household appearing later is logged and ignored until a restart.
- A ZoneGroupTopology event is a trigger to call `GetZoneGroupState`, not a payload to trust: newer firmware is
  reported to send reduced state in events. ZoneGroupTopology is subscribed on one player only.
- A room whose player leaves the topology (or is listed in `VanishedDevices`) is never unregistered: it reports
  `gone: true`, its commands get 404, and it returns if the player does (as Hue, STEP-3). A player listed with
  reason `sleeping` (a portable asleep) is offline instead (503), not gone (STEP-4, owner question 6); a pinned one that
  was asleep at startup shows
  its key as its `name` until it wakes. Players with `IsZoneBridge="1"` (Bridge, Boost) are never rooms.

### 5.4 Grouping

- Join: `SetAVTransportURI x-rincon:<coordinator UUID of the target group>` sent to the joining player.
- Leave: `BecomeCoordinatorOfStandaloneGroup` sent to the leaving player. If it was the coordinator, Sonos hands
  playback to another member: the old group keeps playing and the leaver goes quiet. Documented in `docs/API.md`.
- After every group change, topology is re-read rather than predicted.

### 5.4a Playing on a set of rooms (for liminal)

liminal plays one stream on several bedrooms' speakers as one group, and must set the volume **before** audio
starts (today it plays briefly at the previous volume, then drops). So `stream` and `favourites` take two optional
fields, and the whole sequence is **one command**, queued on the room (the coordinator):

- `members` (room keys): the group becomes exactly this room plus `members`. Rooms not listed leave it, and listed
  rooms leave their old groups. `[]` means "this room alone". Absent or `null` means "keep the current grouping",
  so the stream plays into whatever group the room is already in (documented in `docs/API.md`; liminal always
  sends it).
- `volume` (0–100): **every** room of the resulting group (this room and `members`) is set to it with `SetVolume`,
  each capped at its own maximum (3.3). There is no proportional group volume.
- **Order.** Validate; take the topology write lock; read topology fresh; set each target room's own volume while
  it is still where it is, so a speaker that joins a group that is already playing never plays at its old volume;
  then regroup (5.4) so this room is the coordinator of exactly the listed rooms (if it isn't a coordinator it leaves
  its group first, then unlisted members leave, then listed rooms join); re-read topology and verify (polling the
  same player at 250, 500 and 1000 ms, up to 2 s, while it settles); take the coordinator lock, then downgrade to
  the read lock (3.3); set the URI; play. Without `members` or `volume` the play takes
  only the read lock and the coordinator lock. A failure at any step fails the command with `failedStep` naming the
  step; nothing is rolled back, and the problem says how far it got (STEP-4, 4d).
- **Command spec.** No family, so nothing supersedes it and it supersedes nothing; it depends on `grouping`, and on
  `volume` when `volume` is given; it goes stale after 5 s like other relative commands.
- **Validation, at enqueue.** The room itself or a duplicate in `members` is 400 `invalid-request`; an unknown room
  is 400 with `invalidMembers` (not 404, since the path's room exists); an offline member is 503 `device-offline`;
  `members` has at most 32 entries.
- **Result.** Before it returns success the executor calls `updateReported` for every affected room from its
  synchronous re-read, and `clearSettling` on each room's volume, so the state shows the new `coordinator` and
  `members` and a client needs no extra read. The resolved coordinator is the `Succeeded(applied)` value, so
  `group(to=X)` reports the coordinator it actually joined, which may differ from `X`'s room.
- A listed room that was itself a coordinator leaves its old group as in 5.4: Sonos hands that group's playback to
  another member, so the old group keeps playing and the leaver goes quiet.

### 5.5 Favourites

- Each favourite play browses `ContentDirectory FV:2` on the coordinator (matching by id, below). Commands are
  asynchronous, so the extra 100–300 ms is invisible, and the play never trusts a cache. A cached list of favourites
  exists only for the catalogue (5.1) and the enqueue check. It is refreshed on discovery, on a ContentDirectory event
  (5.7), and by a fallback poll every 10 minutes, so a favourite added in the Sonos app becomes playable within seconds
  without rediscovery, or within the poll interval if events are lost (`sonos.favourites-refresh`, 4). An unknown alias
  at enqueue also triggers one coalesced refresh (the enqueue itself still answers 404 at once). Tests: a
  ContentDirectory event adds a favourite to the cache; the poll does when no event arrives; a missed alias schedules
  exactly one refresh. A favourite's alias is its discovered key (3.1), checked at enqueue against that cached list
  (unknown is 404 `unknown-resource`). At play time the favourite is found in the fresh browse **by its id** (the hash
  of its item id), not by name, so a rename in the Sonos app doesn't break a pinned alias (STEP-4); one that has gone by
  play time fails with `unknown-resource` and refreshes the cache.
- Each favourite's `r:resMD` is passed through as `CurrentURIMetaData`, unescaped exactly once; Spotify, Apple
  Music and TuneIn favourites fail without it (UPnP 714/800).
- Routing by the favourite's `r:type` and its URI scheme (exact match from explicit lists), always on the
  coordinator. An `r:type` of `shortcut` is never playable.
  - direct `SetAVTransportURI`: `x-sonosapi-stream:`, `x-sonosapi-radio:`, `x-sonosapi-hls:`,
    `x-rincon-mp3radio:`, `aac:`, `hls-radio:`, `x-rincon-stream:`, `x-sonos-htastream:`;
  - through the queue: `x-rincon-cpcontainer:`, `x-rincon-playlist:`, Sonos playlists
    (`file:///jffs/settings/savedqueues.rsq#N`), `x-sonosapi-hls-static:`, `x-sonosprog-http:`, single tracks.
    `AddURIToQueue` with `EnqueueAsNext`, then `SetAVTransportURI x-rincon-queue:<coordinator UUID>#0`,
    `Seek TRACK_NR` to the added track, `Play`. The user's queue is not wiped and `PlayMode` is left alone
    (**append**, STEP-4 owner question 4): with shuffle on the seek may land elsewhere, which `docs/API.md` says;
  - any other scheme has no route (`no-playable-uri`).
- **Favourites with no URI.** In the spike (C3), 3 of 5 favourites had no `res` element at all, only `r:resMD`. They
  have no scheme to route by. Step 4 captures one such favourite's `r:resMD` privately, works out how to play it
  (build the URI from its item ID and service descriptor, or play its container through the queue), and adds a
  saved, scrubbed fixture. Until that works, playing one fails with a problem that names the alias and says it has
  no playable URI. It never sends an empty URI. **STEP-4:** a no-`res` `instantPlay` favourite whose `r:resMD` class is
  a container is tried provisionally through the queue as `x-rincon-cpcontainer:<item id>` with its resMD (the form
  other Sonos libraries use); hardware check 11 in step 4e confirms or replaces it, and the catalogue's `playable` says
  which favourites have a route.
- Faults 402/701/714/800 fail the command with the room and alias; a favourite whose music service is no longer
  signed in fails every time, which the problem says.
- **Radio through the relay** (step 11, `docs/STEP-11.md`, ADR-0037). A direct radio favourite whose station has been
  learned and judged suitable is played as `x-rincon-mp3radio://<host>:8791/radio/<favourite id>` with the favourite's
  title and art; state maps that address back to the favourite, so nothing a client sees changes. A room is moved on
  or off the relay by the internal `reload` command (client id `sonos-service`), which checks under the coordinator
  lock, by a direct read and a count of accepted commands, that nothing was done to the group since it was decided on.
  Anything the relay cannot serve well plays directly.

### 5.6 Stream URLs (for liminal)

`SetAVTransportURI` on the coordinator with DIDL-Lite metadata (`object.item.audioItem.audioBroadcast`, a `res`
with `protocolInfo`). Live MP3 streams use the `x-rincon-mp3radio://` prefix so Sonos treats them as radio. HTTPS
needs a certificate the speakers trust. Formats: MP3, AAC, FLAC, WAV, ALAC, Ogg Vorbis. **STEP-4:** an `http` URL
becomes `x-rincon-mp3radio://host/path`; an `https` URL is sent as `https://…` until hardware check 3 shows which
form plays it as radio (perhaps `x-rincon-mp3radio:https://…`). Neither is ever turned into plain http. **v1
promises live MP3 and AAC streams** over http or https; `docs/API.md` says so until hardware check 3 (which also
tries AAC and FLAC) shows more (STEP-4 owner question 5).

- **The URL is validated** at enqueue: `http` or `https` only, a host, no userinfo, at most 2048 characters and no
  control characters; otherwise 400. The service builds the device URI itself from the validated URL, and never
  fetches the URL.
- **An `https` URL is never rewritten to `http`.** The `x-rincon-mp3radio://` form is plain http, so a secure URL
  must be played in a form Sonos fetches over TLS, or fail; it is never downgraded silently. Step 4 checks
  mp3radio with https on hardware.
- **DIDL is built with an XML writer**, text escaped once per layer (the DIDL, then the SOAP envelope), `title`
  capped at 200 characters. Fixtures carry `&`, `<` and `]]>` in titles.
- **`source`** for a stream carries the caller's `title`, never the URI (3.5).
- **Drop, stop and source switch, as measured (hardware probe 4, 2026-12-16, a stereo pair playing an http MP3 as
  `x-rincon-mp3radio`):**
  - **Drop** (the stream's server went away): the speaker played its buffer for about 45 s, then went straight from
    `PLAYING` to `STOPPED` (no `PAUSED_PLAYBACK` or `TRANSITIONING` seen at 5 s resolution). `source`, `streamTitle`,
    `track` and the URI scheme were all kept.
  - **The user's stop in the Sonos app:** for a radio-type stream the app offers stop, not pause. Within about 5 s:
    `STOPPED`, with every other field kept. **This is the same as a drop at every field the service reads**; only the
    time before it differs.
  - **Source switch** (a radio favourite started in the app): playback stayed `PLAYING`; the URI scheme changed
    (`x-sonosapi-stream`), `streamTitle` cleared and `track` became the station's. `source` stayed `radio`, so a
    switch between two radio-type sources shows in the transport URI and the metadata, not in `source`.
  - So a drop **cannot** be told from a user stop. The owner decided (2026-12-16) that **any stop cancels a Sonos
    ramp**, whatever caused it (step 9, STEP-9 2.4).

### 5.7 Events (GENA)

- AVTransport and RenderingControl on every visible player (coordinators change); ZoneGroupTopology and
  ContentDirectory on one. ContentDirectory is only a trigger for the favourites cache (5.5): a change in its
  `FavoritesUpdateID` (or `ContainerUpdateIDs` naming `FV:2`) re-browses `FV:2`, coalesced like other full reads.
  It follows the same one-SID, renewal and 412 rules as the others, and moves to another player with
  ZoneGroupTopology when that player goes.
- SUBSCRIBE sends `CALLBACK: <http://ip:3400/notify/<token>>`, `NT: upnp:event` and `TIMEOUT: Second-1800`;
  renewal sends `SID` and `TIMEOUT` only. Renewal is scheduled at 80% of the timeout **the speaker returned**.
  `<token>` is 32 random hex characters, new for every SUBSCRIBE (STEP-4): NOTIFYs are matched by token and SID,
  which also lets the initial NOTIFY that arrives before the SUBSCRIBE response be held rather than refused (a 412
  there would make the speaker drop the new subscription).
- **Exactly one subscription per (speaker, service).** A speaker keeps one subscription per service for each
  callback address: a second SUBSCRIBE silently replaces the first, whose SID then gets 412 (spike C4). So the
  subscription manager holds one SID per (player, service). It never subscribes again while that SID is live, and
  it re-subscribes only after a 412, an expiry, or a re-subscribe trigger below. A test asserts no duplicate
  SUBSCRIBE when topology events arrive in a burst.
- A renewal answered **412** (the speaker rebooted and forgot the SID, or another SUBSCRIBE from this address
  replaced it) gets a fresh SUBSCRIBE; only a connection
  timeout or refusal marks the speaker offline. Topology showing a changed address or `BootSeq` also re-subscribes.
- `SEQ` is tracked per SID: a lower SEQ is dropped; a gap, or a new SID whose first event isn't SEQ 0, triggers a
  full read (`GetTransportInfo`, `GetMediaInfo`, `GetPositionInfo`; `GetVolume`, `GetMute`, `GetOutputFixed`). The
  initial event after SUBSCRIBE (SEQ 0) is the starting state. SEQ wraps from 4294967295 to 1. No NOTIFY within
  10 s of a SUBSCRIBE means a full read and `household/home.eventsSilent`.
  Full reads are **coalesced per (player, service)**: one in flight and at most one pending, so a burst of spoofed
  or noisy NOTIFYs causes at most two reads, not one each. A full read whose (player, service) received an applied
  NOTIFY while it ran discards its result, so it never overwrites a newer event.
- On graceful shutdown, UNSUBSCRIBE every SID, including one whose renewal is in flight or failed while its lease
  may still run (best effort, 2 s); no late SUBSCRIBE or renewal result reactivates a subscription after that.
- A periodic liveness probe (`GetTransportInfo`, `GetVolume` and `GetMute` on **every visible player** every 60 s;
  STEP-4) catches a speaker that vanished between renewals, and a result that differs from state requests a full
  read, so a lost NOTIFY that changes transport state, volume or mute is recovered within a minute (mute joined the
  probe when mute commands came into v1, 2026-12-11, because a deck key shows it). Every 5 minutes a
  reconciliation re-reads `GetZoneGroupState` and every player's AVTransport and RenderingControl state, spread
  over the period, recovering a lost topology event and any lost metadata- or source-only event. A player is marked
  offline on a refused or unroutable connection, a second reset or two silent checks 10 s apart (only a check counts
  a timeout; any other call's timeout just asks for one; ADR-0043), and online again only on one of our own
  successful calls, never on a NOTIFY (a NOTIFY asks for a check). ZoneGroupTopology and ContentDirectory live on the online player with the lowest hashed id,
  and move when it goes.
- A 401/403 from a speaker means the API is disabled or needs authentication: the room shows `apiDisabled` and
  `household/home` says to check the Sonos app's Connection Security settings.

### 5.8 The NOTIFY listener

- JDK `HttpServer` on `event-port`, with a virtual-thread executor behind a semaphore: at most 32 requests at
  once (503 at once beyond that), and bodies capped at 256 KB (provisional until hardware check 22; 413 beyond
  that, and a 413 on a verified subscription counts as a gap and causes a full read). Time and connection limits
  come from the JDK's own properties (`sun.net.httpserver.maxReqTime` and `maxRspTime` 5 s, which cover the
  header phase too, and `jdk.httpserver.maxConnections` 64), set by the listener's factory before the first
  `HttpServer` is created, each only if unset (STEP-4, 4b). It answers 200 at
  once and processes the event asynchronously, in arrival order per subscription (a lane of 16; an overflow is a
  gap and a full read).
- It accepts only the `NOTIFY` method (405 otherwise), only on `/notify/<token>` (404), only with `Host` equal to
  the advertise address and port (403), only from known player addresses (403), only with `NT` and `NTS` (400),
  and only for tokens and SIDs this process holds; an unknown token or SID gets 412, so a speaker drops
  subscriptions left over from before a restart. A NOTIFY from an address other than its subscription's player gets
  403. SIDs are guessable and source addresses can be spoofed on the LAN; the token is not guessable but may be
  sniffed, so NOTIFY content is still a display hint only: it updates state and never drives a command or marks a
  player online. STEP-4 (4b) has the exact order of checks.
- XML from speakers is untrusted: every parser disables DOCTYPEs, external entities and XInclude and sets
  `FEATURE_SECURE_PROCESSING`. `LastChange` is parsed as a second document after unescaping, and
  `CurrentTrackMetaData` (DIDL, escaped again) as a third. Text that reaches state is sanitised (3.4).
- Raw NOTIFY and SOAP bodies and full URIs are never logged (they can carry music-service tokens); query strings
  are redacted.
- Its own health indicator, and it stops as a `SmartLifecycle` phase in the shutdown order (no JVM shutdown hook),
  since it lives outside Spring MVC.

### 5.9 The client seam

The `device` package defines a `SonosTransport` interface (topology, transport, volume, grouping, favourites,
plays, status and a listener for events); `upnp` and `upnp.link` implement it. `room` and `command` see only
`device`, which ArchUnit enforces (STEP-4). If Sonos retires UPnP for the port-1443 API, a second implementation
replaces it without touching `room`, `command` or `api`.

## 6. hue-service

### 6.1 Endpoints

| Method and path | Action |
|---|---|
| `POST /v1/rooms/{room}/on`, `/off`, `/toggle`; the same under `/v1/zones/{zone}/…` | Optional body `{"transitionMs"}` |
| `POST /v1/rooms/{room}/brightness/up`, `/brightness/down`; the same under `/v1/zones/{zone}/…` `{"step"?,"transitionMs"?}` | A relative step the bridge applies to each lit light (step 10, `docs/STEP-10.md`): `step` 1 to 100 (default `hue.brightness-step`, 5), `transitionMs` at most 800; from off, up turns on at the step and down does nothing; a group with no dimmable lights fails 409 `conflict` (`reason: no-brightness`) |
| `PUT /v1/rooms/{room}/light`, `/v1/zones/{zone}/light` `{"on","brightness","mirek","transitionMs"}` | Any of these together, in one bridge call |
| `POST /v1/scenes/{scene}/recall` `{"transitionMs","brightness","mode":"active|static|dynamic"}` | Recall, queued on the scene's group; body optional; `static` stops a dynamic scene animating, `dynamic` starts its dynamics (`dynamic_palette`) |
| `POST /v1/rooms/{room}/snapshot`, `/v1/zones/{zone}/snapshot` | Remember every light of the group as it is now (6.6); queued on the group, after the commands before it; replaces the group's previous snapshot |
| `POST /v1/rooms/{room}/snapshot/restore`, `/v1/zones/{zone}/snapshot/restore` `{"transitionMs"}` or `{"positionMs","durationMs"}` | Fade every light of the group back to its snapshot over `transitionMs`, each light to its own level, colour and on/off (6.6); `lighting` family; fails 409 `conflict` (`reason: no-snapshot`) if there is none |
| `POST /v1/bridge/home/all-off` `{"transitionMs"}` | Everything off via the `bridge_home` group, queued on `bridge/home`; supersedes queued lighting commands on every group (3.3), and cancels every group's ramp (`all-off`) before its sweep (step 9) |
| `POST /v1/rooms/{room}/ramp`, `/v1/zones/{zone}/ramp` `{"rampKey","curve","from"?,"to","mirekFrom"?,"mirekTo"?,"durationMs","startAt"?,"thenOff"?}` | A curved brightness and colour-temperature ramp, run by the service (step 9, `docs/STEP-9.md` 2.1); `lighting` family; body required |
| `DELETE /v1/rooms/{room}/ramp`, `/v1/zones/{zone}/ramp` `?rampKey=` | Cancel the group's ramp (`deleted`), synchronously, answering 200 with its outcome; 404 `not-found` with `reason: no-ramp` if there is none; skips the 503 and 429 intake checks (step 9) |
| `GET /v1/catalogue` | Every discovered room and zone (key, name), scene (key, name, its room or zone, and its intended level: the mean of its actions' brightness, an "off" action counting as 0) and light (key, name, `rooms[]` and `zones[]`, capabilities), each saying whether its key came from a pin (`pinned`, decided in `KeyResolver`; step 8.1); for CineLight's Lighting screen, liminal's settings and the admin screens. Served from the service's cache, so a client's read never causes bridge traffic; changes emit `catalogue-changed` (3.4) |

- `brightness` is a **decimal percentage with two decimal places**, 0 < b ≤ 100 (the bridge treats 0 as minimum,
  not off). CineLight converts from its 1–254 scale. Whole percentages are too coarse for a dusk fade's tail (step 9
  samples at 0.39% steps and finer), so step 3 checks on the bridge that decimal values are accepted and records how
  they are rounded.
- `mirek` is 153–500. Lights without colour temperature ignore it.
- Setting brightness or mirek on a room that is off turns it on.
- `transitionMs` is 0 up to 6,000,000 ms (100 minutes), the bridge's own `dynamics.duration` maximum, measured on
  hardware on 2026-12-16 (probe 1: 6,000,000 accepted, 6,000,001 refused with "Input Dynamics Duration value out of
  range"; the provisional 6,553,500 was refused); there is no cap of ours below the bridge's maximum.
- **During a transition the bridge reports the target at once** (probe 2: a 20 s rise read the target at 5, 10 and
  15 s, through the service and directly), so `reported` never shows an in-between value.
- **A group takes `color_temperature.mirek`** (probe 3): one `grouped_light` call set every colour-temperature light
  of the group. Mixed groups (some lights without colour temperature) were not probed. liminal's sleep fade
  gives a step a transition
  of up to about 10 minutes (owner decision 2026-12-05: the curve's shape must survive exactly; see step 9), and
  step 9 splits any longer gap into chords. A step 9 ramp call's transition is at least 500 ms (the floor applies to
  the transition on Hue, and never moves a point's offset; on Sonos it applies to the gap between points).

Group `reported` state: `id`, `online` (false while the bridge is unusable: offline, `tlsFailed` or
`keyRejected`), `on` (true if any light is on), `brightness`, `activeScene` (the scene in that group whose
`status.active` isn't `inactive`, else null), `snapshotAt` (ISO-8601 time of its snapshot, or null, 6.6), and
`gone: true` once the group has left the bridge (the platform never unregisters a resource, so it stays until
restart and its commands get 404). Colour temperature: the bridge returns none for groups, so from step 9 (H5 D23)
the group reports `mirek` (also in `desired.lighting`), the rounded mean of `color_temperature.mirek` over the
group's lit lights whose `mirek_valid` is true, else null. It is **approximate** (lights in xy mode drop out, and each
light clamps a request to its own range), so it is **excluded from settle matching**: `lighting` settles on its other
fields and on the settle timeout. A ramp's `mirekFrom` defaults to it (STEP-9 2.6).
Bridge state (resource `bridge/home`): `id`, `online` (the same fold; it is false until the first catalogue exists,
as commands get 503 until then), `on` (the `bridge_home` group), `unresolved` (pins and resources with no usable
key), `tlsFailed` (the bridge's certificate didn't verify, 6.5), `keyRejected` (the bridge refused the app key with
401 or 403, so it may have been revoked; STEP-3 "Status seam"; like `snapshotAt`, it goes into `docs/API.md` in
step 6). **Scenes are catalogue entries, not resources:** they have no state of their own; a recall is queued, and
its outcome recorded, on the scene's group (STEP-3). A group's `reported` state also carries
`snapshotAt`, the time of its snapshot or null (6.6), so a client can tell that a restart lost it.

### 6.2 Bridge calls

- **One FIFO limiter for the whole bridge**, behind the per-resource queues. Group calls (`grouped_light`, a
  scene, the light listing) are at most 1/s; light calls, which only snapshot restore makes in v1, at most 10/s. The
  spike saw no 429 up to 2/s, but the bridge
  merges events to about one per second per group, and 1/s keeps headroom for CineLight on the same bridge. The
  10/s per-light class comes with the first per-light endpoint, which is snapshot restore (6.6): the limiter
  then **spaces** calls rather than budgeting them: it keeps the earliest time the next call may go, a call
  waits until then, and sending it moves that time on by 1 s after a group call and by 100 ms after a light call.
  There is no stored allowance, so an idle bridge allows no burst, groups stay at 1/s, lights at 10/s, and a mix
  never exceeds either (the spacing a call leaves is its own cost). A
  command that makes several calls acquires per call, so other groups' commands interleave between its calls. **The
  limiter is a plain FIFO and merges
  nothing.** Each group's queue hands the executor one command at a time, so the limiter never holds two commands
  for one group. All merging is the queue's combining and supersession on the group's queue (3.3): toggles cancel
  in pairs, and `on`, brightness, mirek and transition are combined into one `light` command before it runs. A
  scene recall is a different bridge call and is never combined into a `grouped_light` PUT, so a light update
  queued after a recall runs after it. A command waiting at the limiter is already running and can't be merged;
  that wait is about a second at most, also behind a restore, since it acquires one call at a time.
- **Overlapping groups.** A room and a zone can share lights, so a command on one changes what the other's state
  shows. Step 3 must: keep an overlap map from the bridge's group membership; clear settling on every overlapping
  group when a command on one succeeds; and document that commands on different groups reach the bridge in the
  order they get through the limiter, which is the only cross-group order there is.
- A 429 is retried with backoff until 5 s after the call's **first attempt** (not since enqueue, so time queued
  doesn't eat the budget), then fails with `rate-limited`. A connection reset before any response is retried once
  on a new connection. The bridge counts as offline only after a refused connection, no route, a TLS failure, a
  second reset or two consecutive timeouts, and a command that causes that triggers an immediate probe.
- Results are typed: success, the bridge's `errors[]` (as a 4xx/5xx problem), 429, offline. No call is reduced to a
  boolean.
- HTTP/1.1, a command client with 2 s connect and 5 s request timeouts, and a separate client with no request
  timeout for the event stream. The `hue-application-key` header is never logged.

### 6.3 Event stream

- Exactly one connection. The bridge keeps no event buffer (1), so on every connect and reconnect the order is:
  1. open the event stream and **buffer** its events, applying none yet;
  2. `GET /clip/v2/resource` for the full resync, and replace the cache with it;
  3. apply the buffered events in arrival order, then apply live events as they come.

  Hue deltas carry absolute field values (`on: true`, a brightness), so replaying an event the snapshot already
  includes is harmless, and replaying the buffer in order converges on the latest value. Nothing that changed
  between the stream opening and the GET is lost. Only after step 3 is the stream "caught up", which is when the
  service's state counts as fresh (7). The buffer is bounded (1,000 events); overflow restarts the sequence.
- As a safety net for anything the bridge silently drops, a reconciliation `GET /clip/v2/resource/grouped_light`
  and `GET /clip/v2/resource/scene` runs every 5 minutes; differences are applied to the cache and logged.
- Reconnect with jittered backoff (1 s to 60 s). A liveness probe (`GET /resource/bridge` every 30 s) drives
  `bridge.online` and forces a reconnect, since the bridge sends no keep-alive. In the spike the stream held
  for an hour with only the opening `: hi` comment, and quiet gaps of about 20 minutes.
- **A refused key recovers on the next success.** A 401 or 403 sets `keyRejected`, which takes `online` to false and
  makes commands get 503 at enqueue, so no command reaches the bridge. Only a successful call clears it, so recovery
  waits up to one probe period (30 s) for the liveness probe, or for a catch-up, after the key is fixed.
- Reported state is the latest event's value, never a count of events: the bridge merges events to about one per
  second per group (spike B6), so a command needn't get an event of its own. A command's outcome comes from the
  PUT's response, not from waiting for an event.
- grouped_light events map to rooms and zones through `owner.rtype`. Add and delete events, and name changes on
  rooms, zones and scenes, rebuild the catalogue (keys, pins and the overlap map; STEP-3). `error` events are logged.

### 6.4 Names

Keys are derived from names and may be pinned to a hashed `id` (STEP-3, 3b "Keys and pins"). Two rooms, zones or
scenes that derive the same key are unresolved (logged, listed in `bridge/home.unresolved`, 404 on use), not a
guess.

A scene's key is `<groupkey>_<scenekey>` (for example `cinema_relax`), because most rooms have a scene with the
same name. If that is over 32 characters or collides with another, the scene is unresolved (logged) unless a config
pin maps its key to the scene's hashed id (3.1). Step 3 must implement this.

### 6.5 TLS

- Connect to `bridge-ip`. A custom `X509ExtendedTrustManager` checks the chain against the bundled Signify
  roots (6.5 below) without hostname verification, then checks the leaf CN equals `bridge-id`, ignoring case. The
  bridge sends only the leaf, so the CA must verify the leaf directly. The leaf has no SAN, so CN is the only
  identity (spike B2). It doesn't use the JDK-wide
  hostname-verification switch.
- `tls.pin-sha256` pins the leaf's public key (SHA-256 of its SubjectPublicKeyInfo, which survives a re-issued
  certificate with the same key) for a bridge no bundled CA covers. There is no way to turn verification off and
  no CA-bundle override: an unverified connection would hand the app key to anyone on the LAN who can intercept
  traffic.
- A failure logs the leaf certificate's subject, issuer and SHA-256, so it can be pinned; `docs/SETUP.md` gives the
  `openssl s_client` command for diagnosis.
- **Only the legacy root ships** (revised 2026-12-06, STEP-3): `C=NL, O=Philips Hue, CN=root-bridge`, ECDSA P-256,
  valid to 2038-01-19, SHA-256
  `F0:BD:8E:65:09:E8:2F:77:4D:63:BC:00:9D:53:88:C9:69:FE:3D:CF:7D:6D:54:1D:63:51:B7:2B:89:8D:8A:CF`. On 2026-12-06
  `openssl verify` against it passed for this bridge's own leaf, so it is the CA that signed it. The newer
  "Hue Root CA 01" (SHA-256
  `D8:B8:94:48:B2:AF:8E:16:76:18:5A:C0:72:19:EE:9D:CB:C8:F0:1C:12:2A:02:6A:2A:4B:7B:5C:FE:03:28:B8`,
  recorded for reference) does **not** ship: bridges on it chain through an intermediate that Signify doesn't
  publish and the bridge doesn't send, so the root alone verifies nothing real. If firmware moves this bridge to
  that chain, `bridge/home` shows `tlsFailed`, the log gives the leaf's SPKI hash, and the owner sets
  `tls.pin-sha256` (SETUP.md). When verification fails, the client backs off (1 s to 60 s) instead of retrying
  hot. After each full read the service also checks `bridge.bridge_id` against `bridge-id`.

### 6.6 Snapshot and restore (CineLight's credits)

CineLight's intent (owner, 2026-12-05): when a film starts the room goes to "movie night", and over the closing
credits it fades back to **how the room was before the film**, each light to its own level and colour, not to a
fixed stop scene.
- **Snapshot.** `POST …/snapshot` is a command with no family (it changes nothing) that **depends on `lighting`**
  (3.3), so a later lighting command can't supersede an earlier one across it: with `on`, snapshot, recall queued,
  the snapshot sees the room on. It reads the group's lights with one `GET /resource/light` call (a group-class
  call at the limiter) and keeps, for each light of the group: `on`; brightness; its colour as mirek when
  `color_temperature.mirek_valid` is true, else as xy (CLIP v2 has no colour mode field); `gradient.points` and
  `mode` when the light has a gradient; and `effects.status` when it has effects (a GET returns `status`; a restore
  writes it back as `effects.effect`). Lights without dimming keep only `on`.
- **Kept in hue-service memory** (owner O20). One snapshot per group, keyed by the group's Hue id (so a rename keeps
  it), replaced by the next, kept after a restore
  (a second restore works), and **lost on restart**. The group's `reported` state carries `snapshotAt` (ISO-8601, or
  null), so a client can tell; it is documented in 6.1 and, in step 6, `docs/API.md`, because `reported` is untyped in
  `openapi.json`. Nothing is written to the
  bridge, so nothing appears in the Hue app.
- **How long.** The body gives the fade's length in one of two forms, exactly one of them (both or neither is
  400 `invalid-request`): `{"transitionMs"}`, the length itself (CineLight knows the credits' length), or
  `{"positionMs","durationMs"}`, a playback position and the length of what is playing, so the fade runs to the
  end: `durationMs − positionMs`, with `0 ≤ positionMs ≤ durationMs` (else 400). Either way the service turns it
  into an **end time when it accepts the command** (`enqueuedAt` + the length), so time spent queued or at the
  limiter shortens the fade instead of pushing its end past the film's end. Each light's duration is the time
  left to the end time when its call is sent, clamped at 0 and capped at the bridge's maximum (6.1); a fade longer
  than the maximum ends early rather than being split (unlike step 9's ramps). A restore whose end time has
  passed when it runs applies the snapshot at once.
- **Restore.** `POST …/snapshot/restore` is in the `lighting` family but **covers nothing**, so it never
  supersedes a queued command: earlier commands simply run first. Off, all-off and a scene recall queued after a
  restore cover it (the user's later choice wins). Its `desired.lighting` is the value before it, unchanged
  (revised in STEP-3: a spec's hooks must be pure, and a value read from the replaceable snapshot would go stale). It
  leaves no settling value once it has succeeded (`settlesOnApply`, step 10): it has no target of its own to wait
  for, and holding the value before it would make a toggle or a brightness step act on the room as it was before
  the fade. It
  sends one `PUT /resource/light/{id}` per light of the snapshot that
  is still in the group, taking the limiter's light class **one call at a time**, so other groups' commands
  interleave between its calls. A light that was off fades down and ends `on:false`; one that was on gets
  `on:true`, its brightness, exactly one of its colour temperature, its gradient or its xy colour (CLIP v2 treats them
  as rival modes), and `effects: no_effect` unless the snapshot had an effect.
  Lights without dimming can't fade: they switch at the start of the restore, not at the end.
- **Failures.** A restore with no snapshot when it runs (it isn't checked at enqueue: a snapshot may be queued
  ahead of it) ends as a `failed` outcome with type `conflict` and `reason: no-snapshot` (3.1), a 409 only under
  `Prefer: wait`; CineLight then recalls its stop scene. A light call's 429 is retried until 5 s after **that
  call's** first attempt, not after enqueue. If a light call fails, the restore still sends the rest (the earlier
  lights are already fading); the outcome is `failed` with the first problem and `failedStep: light/<key>`, and
  settling on the group is cleared. On success it clears settling on overlapping groups (6.2).
  A **snapshot** is whole or not kept: if the light read lacks a light of the group, or a light of the group does
  not parse or does not say whether it is on (a missing `on` is not "off"), the command ends `failed` with type
  `device-error` and `failedStep: light/<key>`, and the group keeps its earlier snapshot. A light that is absent
  from the read also starts a topology reconciliation, to heal a lost delete event.
- Tests: snapshot then restore sends each light its own values with durations that end together; `on`,
  snapshot, recall queued → the snapshot sees on; a restore queued behind other commands supersedes none of them,
  and a recall after it covers it; both body forms give the same end time; both or neither is 400, and so is a
  position past the duration; a restore delayed in the queue ends at the same time, and one run after its end
  time applies at once; a light that was off ends off; xy, mirek, gradient and effect are restored as captured; a
  light no longer in the group is skipped; a mid-list light failure still sends the rest and fails with
  `failedStep`; restore without a snapshot fails `no-snapshot`; a snapshot whose read lacks, cannot parse or has no `on`
  for a
  light of the group fails `device-error` with `failedStep: light/<key>` and keeps the earlier snapshot, and an
  absent light also starts a topology reconciliation; the snapshot survives a restore; the limiter keeps
  light calls at 10/s and group calls at 1/s in one mix, and a group command waits at most about 1 s behind a
  restore.

## 7. deck-adapter (port 8783, localhost only)

Planned in detail in `docs/STEP-5.md`; this section keeps the rules.

- **A client, not a device service.** It follows both services' event streams and pushes what the deck shows into
  Companion custom variables. Button presses never pass through it (below), and nothing polls. It serves only
  `/actuator/health` and `GET /v1/variables` (every variable name the configuration produces, with its push status,
  never a value; it replaces a `--print-variables` flag), both on `127.0.0.1`. It reads the services' wire format
  with its own tolerant reader, never `platform-core`'s `state`, `codec` or `command` types, and reads no REST
  endpoint of either service.
- **Streams.** One connection per service at a time, with its own `X-Client-Id: deck_adapter` (the buttons send
  `deck`) and HTTP/1.1. It resumes with
  `Last-Event-ID`; a snapshot (including the one an epoch change brings) replaces that service's mirror; a
  non-snapshot event of another epoch, or a first event that isn't the snapshot it asked for, is a protocol error and
  forces a fresh snapshot, as does a malformed or oversized (over 1 MiB) event. Gaps in `seq` are normal (3.4). After
  45 s with no event or heartbeat it reconnects. Reconnects back off from 1 s to 30 s with jitter, honouring
  `Retry-After` on a 503 (`subscriber-limit` included); a protocol error never resets the backoff. A resumed stream
  counts as caught up at its first heartbeat, which the service queues behind the replay.
- **Pushes.** Only changed values are pushed, coalesced per variable (the latest value wins), one request at a time,
  at most 20 a second, each with an overall 2 s deadline covering its body (3.3). Every `resync-period` it pushes
  everything again **from its cache**; after a reconnect, the snapshot (or the replay) refreshes the cache first.
- **The deck shows intent.** A field that belongs to a command family shows the family's `desired` value when present,
  else `reported` (3.4), so a press changes its key at once and a failure flips it back.
- On a failed or `dropped_stale` command outcome **for the deck's own commands** (`clientId` is `deck`, 3.2) that
  finished within the last 10 s, it pushes `deck_last_error` (`<key> <command>: <reason>`, at most 40 characters),
  cleared after 10 s: the one failure signal a deck user sees. Another client's failures never show on the deck, and
  neither does a press the service refused at enqueue (it never reaches the stream).
- A 404 from Companion is logged once per variable ("create it in Companion") and retried at the next resync; any
  other 4xx parks that one variable until the resync, so it can't stall the rest. Only a 5xx, a refused connection or
  a timeout means Companion is down: logged once until it returns; then everything is re-pushed, since Companion may
  have restarted.
- **Freshness is tracked per service, not per push.** Resending the cache proves only that the adapter is alive, not
  that its view is current, so the adapter keeps two kinds of timestamp (Unix seconds), pushed every `sync-period`
  (15 s), and a service's also the moment its stream becomes fresh, so an outage of up to about 60 s never greys its
  keys:
  - `sonos_sync_ts` and `hue_sync_ts` advance only while that service's stream is **fresh**: connected, its
    snapshot or replay fully applied since the last (re)connect, and an event or heartbeat received within the last
    30 s (the services send a heartbeat every 15 s, 3.4). While a stream is disconnected or still catching up, its
    timestamp stops advancing, even though the cache resync keeps running.
  - `deck_sync_ts` is the adapter's own heartbeat, pushed every tick whatever the streams' state.
- A service's buttons use an expression feedback that greys out when that service's `*_sync_ts` is over 90 s old
  (`$(internal:time_unix) - $(custom:hue_sync_ts) > 90` with the internal "Variable: Check boolean expression"
  feedback, shown working in spike D3). If `deck_sync_ts` is stale too, the adapter itself is down. While a service is
  unreachable its keys keep their last values (greyed after 90 s) and `<service>_link` reads `offline` at once. On
  graceful shutdown, the adapter pushes only `*_link=offline`: `*_online` describes the bridge and the household,
  which are still online, and the buttons still work.
- Variables (keys from config; every name is `[a-z0-9_]`, at most 53 characters):

| Variable | Value |
|---|---|
| `sonos_room_<room>_playing`, `_online` | `1` / `0`; playing counts `PLAYING` and `TRANSITIONING` |
| `sonos_room_<room>_grouped` | `1` when the room's (effective) group has more than one room |
| `sonos_room_<room>_muted` | `1` while the room's own speaker is muted (a pending mute counts, from `desired.mute`), else `0` |
| `sonos_room_<room>_track` | `Artist – Title`, the title alone or the stream title, cut to 40 characters (already sanitised by the service) |
| `sonos_room_<room>_volume` | `0`–`100`, or empty (offline or fixed volume) |
| `sonos_room_<room>_favourite` | The key of the favourite the room is loaded with, or empty (offline, gone, or nothing known loaded); a feedback compares it with a key, `$(custom:sonos_room_lounge_favourite) == 'radio_one'` |
| `sonos_room_<room>_item` | `<provider>:<type>:<id>` of the music item the room is loaded with (`apple-music:album:1234567890`), or empty (offline, gone, not an item, or not yet known); eight variables a Sonos room, so at most 31 rooms in 256 variables |
| `hue_room_<room>_on`, `hue_zone_<zone>_on` | `1` / `0` |
| `hue_room_<room>_brightness`, `hue_zone_<zone>_brightness` | `0`–`100`, or empty when unknown |
| `hue_scene_<scene>_active` | `1` / `0`: `1` when some room or zone that is on has this scene as its `activeScene`. Scene keys are unique per bridge and a scene has one group, so no catalogue read is needed |
| `hue_online`, `sonos_online` | `1` / `0`, from `bridge/home` and `household/home` |
| `hue_link`, `sonos_link` | `ok`, `syncing`, `stale` or `offline`: the adapter's own stream to that service |
| `sonos_sync_ts`, `hue_sync_ts` | Unix seconds, advanced only while that service's stream is fresh |
| `deck_sync_ts`, `deck_last_error` | Unix seconds (adapter heartbeat); short text or empty |
| `music_<entry>_name`, `_item`, `_play` | Only with `deck.music-url`: the label (40 characters), `<provider>:<type>:<id>`, and the `"item":{…}` part of a play body. Persisted in Companion; emptied only when the entry leaves a list that is `ok`, except that `_play` is emptied first and filled last around a change (STEP-12B section 5). `music_online`, `music_link` and `music_sync_ts` are as for the other services |

- Companion layout for the Mini: a home page (Sonos play/pause, Hue room toggle, a scene recall, all-off, page keys)
  and one page per service. Step 6 (STEP-6 6b) ships only a placeholder template with the two Generic HTTP connections
  and the custom variables (`companion/home-control.companionconfig`, `companion/variables.txt`); the layout is a
  proposal in `companion/README.md`, which the owner confirms or changes on the hardware (STEP-5 5d, checks 12 and
  13), and the real buttons are made in Companion's UI and exported to the private backup.
- Companion buttons call the services directly (Generic HTTP: bodyless `POST`, header `X-Client-Id: deck`, which
  must be a valid key, since the services label anything else `invalid`), so they
  keep working while the adapter is down; only feedback goes stale, and `deck_sync_ts` shows that.
- deck-adapter health reports each stream's freshness (link state, last activity age) alongside Companion
  status (3.6), informational only.

## 8. Testing

- **Unit tests** for everything in `core/`, `upnp/`, `client/`, `events/`, `companion/` and the platform modules,
  with fakes for device clients.
- **Time:** every class that waits, schedules or measures age takes a `java.time.Clock` and a scheduler; tests
  advance a manual clock. `Thread.sleep`, `TimeUnit.sleep` and `LockSupport.park*` are banned in `src/test` outside
  the fixtures (the shared `TestRules`, ArchUnit; a real-time wait uses `Stubborn.spinUntil` or `Pause.until` from
  the fixtures, and every module's architecture rules are the shared `ServiceRules`, `ClientRules` and `TestRules`,
  each with a bite test: ADR-0026, H6e.1). Awaitility only for hand-offs between threads. The fakes
  (`ManualScheduler` with its clock, a recording subscriber, a command-spec builder) ship in
  `platform-core`'s test-fixtures jar (package `…platform.core.testing` only), and services depend on it in test
  scope. The Dockerfile therefore builds with `-DskipTests`, not `-Dmaven.test.skip=true`, so that jar exists.
- **Test patience** (`TestPatience` in the fixtures jar; H6e.2, D6). A test never waits with a hard-coded number.
  A passing test waits for none of these; each only turns a hang into a failure. Four values:
  - `PATIENCE` is `-Dhome.test.patience` in seconds, 20 by default and 3 under PIT: a hand-off between threads.
  - `NETWORK` is `max(PATIENCE, 8 s)`: a wait that depends on the JDK HTTP client, a fake server or a thread that
    does I/O. It is 8 s under PIT, more than twice the 3 s a first TLS exchange can take.
  - `READS` is `max(2 s, PATIENCE / 10)`: how long a thread may take to read a ticker a few more times.
  - `SOCKET` is a fixed 20 s that PIT never shortens: a timeout handed to the code under test, and how long a fake
    server holds a connection, which must outlast the test's own wait. (The test JVMs also set
    `-Dsun.net.httpserver.maxRspTime=5`, which cuts a JDK fake server's holds at 5 s.)

  **The sort rule** for a literal duration in a test: a real wait on real time uses one of the first three; a
  value handed to the code under test, or a fake's hold, is `SOCKET`; a value on a manual or virtual clock is a
  domain value and stays literal; a hang guard (`assertTimeoutPreemptively`, `@Timeout`) or a bound on CPU work is
  named with a comment saying why it is not patience. A wait whose passing path includes a real production period
  of 3 s or more adds that period as a floor (`PATIENCE.plus(Duration.ofSeconds(Watchdog.PERIOD_SECONDS))`), and a pair
  of waits that
  belong together is converted together (`orTimeout(PATIENCE)` with `succeedsWithin(PATIENCE + 5 s)`, so the
  clearer timeout fires first). `Eventually.await(what, condition)` in the fixtures waits on `NETWORK`.
- **Sonos XML fixtures:** topology (a stereo pair, a sub, surrounds, two households), `LastChange` events,
  favourites (radio, Spotify, playlist, container), SOAP faults, DIDL titles containing `&`, `<` and `]]>`, and an
  XXE payload that must be rejected. **Fixtures, pacts and examples use placeholder names** (`lounge`, `bed1`,
  `guest_room`), never real room, scene or favourite names (the repo is public).
- **Fake devices, no WireMock:** WireMock 4 is still a beta and its Jetty clashes with Boot's. Instead:
  - Spring's `MockRestServiceServer` for `RestClient` calls (Companion; the adapter's `RestClient` runs on a
    request factory backed by `DeadlineExchange`, so a push still has one overall deadline, tested against a stalling
    JDK `HttpServer`, STEP-5);
  - a JDK `HttpsServer` fake bridge (`FakeBridge`, with a test CA generated at test time, never a committed key) for
    the Hue bridge, including a held-open event stream that pushes on demand;
  - the JDK `HttpServer` as a fake speaker accepting SOAP, SUBSCRIBE, UNSUBSCRIBE and sending NOTIFY.
  Every server, including the NOTIFY listener under test, binds port 0.
- **SSDP** is behind an interface; the parser is tested from fixtures. The one real-socket test is not tagged yet
  (`docs/H5-REVIEW.md` D21).
- **Contracts:**
  - **OpenAPI is the published contract.** Each service's generated `openapi.json` is committed, a test fails when
    the running service drifts from it, and CI runs `openapi-diff` against the latest final `v*` release and, from
    `v1.0.0`, fails on a breaking `/v1`
    change or a deleted spec (owner, 2026-12-08; enforcement starts at v1.0.0, owner, 2026-12-10, ADR-0028). Against a
    `v0.x.y` release it is advisory: it prints the change log and a notice, and a deleted spec only warns. With no
    final tag it diffs against the base branch, advisory too (a deleted spec warns). Nothing is enforced before v1.0.0.
  - **Pact** (owner's choice) checks what each consumer actually relies on. Consumer tests in deck-adapter write to
    the committed `pacts/` folder (`pact.rootDir=${maven.multiModuleProjectDirectory}/pacts`); providers read it
    with `@PactFolder`, and a missing pact fails. CI fails if
    `pacts/` changed during the build (a stale pact). deck-adapter sits before the services in `<modules>`, so one
    clean build writes the pacts, then verifies them. One consumer test class writes each pact file, and every
    matcher has a fixed example, so the files are the same bytes on every run; CI deletes `pacts/*.json` before the
    build, so an orphaned file shows up too. A Pact version bump (Dependabot) changes the files' metadata, so someone
    regenerates and commits them. Until step 8 the only consumer is `deck-adapter` (event messages, plus one HTTP
    interaction, the refused open of `GET /v1/events` from an address holding eight streams); there is no pact for
    Companion's buttons, which the services' bodyless-request tests and the step 5 hardware checks cover instead
    (STEP-5, 5c). **Step 8 adds `admin-app` as a second consumer** (REST only): `SonosReadsPactTest` and
    `HueReadsPactTest` write `pacts/admin-app-sonos-service.json` and `pacts/admin-app-hue-service.json` (state,
    catalogue, commands and, for Sonos, a favourite's art), verified by `SonosAdminPactTest` and `HueAdminPactTest`.
    admin-app also sits before the services in `<modules>`, so one clean build writes its pacts before the providers
    verify them (STEP-8, 8a to 8d).
    The provider artifact is `au.com.dius.pact.provider:spring7`.
    `pact_do_not_track=true` is set for every surefire run. REST interactions verify through
    `Spring7MockMvcTestTarget`, event payloads (V4 message interactions) through
    `MessageTestTarget`, chosen per interaction. Pact checks payloads, not stream behaviour, so ordering, snapshot,
    resume and slow-consumer handling have their own tests. A Pact Broker comes when consumers in other repos do.
- **Spring tests:** one `@SpringBootTest` per service (context loads with fakes), plus `@WebMvcTest` slices for the
  command endpoints, the OpenAPI drift test and the Pact provider tests. All are tagged `spring`; Pact tests are also
  tagged `pact`. The starter's filters, controllers and SSE endpoint are covered here (JaCoCo counts them), not by
  PIT.
- **Security tests:** a preflight gets no CORS headers; any `Origin` gets 403; a `Host` that isn't an IP literal,
  `localhost` or allowed gets 403, and one that is passes; a 16 KB body limit gives 413; the 9th `/v1/events`
  subscriber from one address gets 503; the NOTIFY listener rejects other methods, a wrong `Host`, oversized bodies
  and an XXE payload; the Hue app key never appears in captured logs, and neither does any URI, token or Companion
  variable value; a stalling fake (a body that trickles) fails the call at its overall deadline, for a device call
  and for a Companion push.
- **Real devices:** `@Tag("real-device")` smoke tests, run by hand on `dockermacmini`, never in CI.
- **Architecture (H4, ADR-0026):** every module has an explicit `layeredArchitecture()`, a rule that every class sits
  in a listed package, and `beFreeOfCycles` over one slice per package (`PackageSlices` in platform-core's test
  fixtures, so the root package and nested packages count). A client may use only platform-core, platform-client and the starter's
  public wiring (the `spi` types and `HomePlatformWebAutoConfiguration`): the shared `ClientRules` ArchUnit rule in
  platform-core's test fixtures, which deck-adapter uses, and an enforcer `bannedDependencies` rule in its pom that
  bans every `org.gregochr.home` module except platform-core, platform-client and the starter. `maven-dependency-plugin:analyze-only`
  with `failOnWarning` runs at
  `verify`; its ignore lists name exact artifacts, each with a reason beside it.
- **Coverage:** every class 95% lines and 90% branches. Only `*Application` classes are excluded, with the reason in
  the pom. Prefer sealed types and exhaustive switches to unreachable `default` branches.
- **Mutation testing:** PIT targets `core`, `upnp`, `client`, `events`, `companion`, `platform-core` and the
  starter's non-web classes, excludes `*Application`, `config`, `api` and `org.gregochr.home.platform.web` packages, and
  excludes tests tagged `spring`, `pact` and `real-device`
  and ArchUnit tests (a drift test, as in goldenhour, keeps those lists honest). `STRONGER` mutators, 85% mutation
  score, no separate coverage threshold (JaCoCo owns that), 4 threads. It runs in its own parallel CI job on every
  PR (`-Ppit`). A weekly full run that opens an issue on failure is planned but not yet scheduled
  (`docs/H5-REVIEW.md` D21). CI runs it as parallel shards per module
  (DEVELOPMENT.md); sonos-service has three, `upnp`, `upnp.link` and the rest (STEP-4, "Gates and delivery").

## 9. Operations

- **Images:** a matrix job builds each service's image on every PR with `push: false` and `contents: read` (each
  service joins the matrix in the step that creates it). Only the publish job has `packages: write`, and only on a
  push to `main` or a `v*` tag: `main` pushes immutable `sha-<short>` tags to GHCR, a tag `vX.Y.Z` also pushes the
  version. `build-push-action` runs with `provenance: mode=max` and `sbom: true`, and
  `actions/attest-build-provenance` signs each image. GHCR packages are public (nothing secret is baked in;
  `.dockerignore` excludes `.env`, `config.yaml` and `secrets/`), so the host needs no registry token.
- **Pinning:** base images are `tag@sha256:…` and third-party actions are pinned to commit SHAs; Dependabot keeps
  both current. Workflow `pip install`s use `--only-binary :all:` with pinned versions (SonarCloud rule S8541).
- **Dockerfile:** poms first, then dependency resolution for layer caching. `dependency:go-offline` fails on the
  reactor's own SNAPSHOT modules, so the cache layer runs `-pl $MODULE -am dependency:resolve
  dependency:resolve-plugins` with `-DexcludeGroupIds=org.gregochr.home`. Then `-DskipTests` (see above), a fixed
  `finalName`, Spring Boot's layered `jarmode=tools extract`, `-XX:+ExitOnOutOfMemoryError`, `USER 10001`, and a
  `HEALTHCHECK` on `/actuator/health/liveness` with `--start-period=60s --interval=10s --retries=3` (a
  bash probe over `/dev/tcp`, `docker/healthcheck.sh`, since the JRE image has no `curl`; ADR-0016 note).
- **Compose hardening:** per service `mem_limit: 384m`, `pids_limit: 256`, `cpus: 1`, `read_only: true` with a
  tmpfs `/tmp`, `cap_drop: [ALL]`, `security_opt: [no-new-privileges:true]`, and `stop_grace_period: 20s`. The
  JVM's `MaxRAMPercentage` then applies to the container limit, not to host RAM shared with goldenhour and Postgres.
  deck-adapter has no `depends_on`: it copes with either service down, and `service_healthy` would only let one
  failed service keep the other's feedback off the deck (STEP-5, 5d). Image references are digests, never tags, from
  the compose override `compose.images.yaml` that `deploy.sh` writes next to `compose.yaml`
  (`docker compose -f compose.yaml -f compose.images.yaml up -d`). `compose.yaml` itself names a fallback tag that
  does not exist (`…:set-by-deploy-sh`), so `docker compose config` stays valid without the override and a start
  without it fails to pull; there is no `latest` and no `.env`. Only services that exist have an entry.
- **admin-app is the fourth module** (step 8, STEP-8 8a), and the release stays one unit (ADR-0023): it joins the
  image build and publish matrices (port 8784), `compose.yaml` (no secret, no `depends_on`: it copes with either
  service down), `deploy.sh`'s module list and health wait, and `release.sh`'s module list and probes (8781 to
  8784). A failed admin-app start rolls all four back, so a fix to another module waits for the admin app or is
  deployed with `HC_MODULES` leaving it out. **Redeploying a tag from before admin-app** needs
  `HC_MODULES="sonos-service hue-service deck-adapter"`, since that tag has no admin-app image. Its GHCR package is
  private when first published; the owner makes it public before the first deploy that includes it, since
  `release.sh` refuses a private image (`docs/SETUP.md`).
- **music-service is the fifth module** (step 12.3b.2, STEP-12B): it joins the image matrices (port 8785),
  `compose.yaml` (no secret, no `depends_on`), `deploy.sh`'s module list and health wait, `release.sh`'s list and
  probes (8781 to 8785) and the watch. It alone mounts a second path, the folder `./music`, read-only; the folder and
  never the file, so that an editor's replace is seen. `release.sh`'s host part stops before removing or replacing
  anything, and `deploy.sh` before changing anything, when music-service is being deployed and the folder is missing, since `up -d` would otherwise fail and roll the whole release back; a
  missing or wrong `music.yaml` never fails a deploy or health. `backup.sh` takes `music.yaml` when there is one.
  Five apps at 512 MB are a 2.5 GB ceiling. It gets no firewall rule until a client off the box needs one. A tag from
  before it (or before admin-app) still redeploys: `release.sh` works out the apps the tag's `compose.yaml` lacks,
  removes their containers and takes them out of `release.json`.
- **Host layout** (`/opt/home-control`): `compose.yaml` and `deploy.sh` (copied from the tag being deployed),
  `config.yaml`, `compose.images.yaml` and `release.json` (both written by `deploy.sh`), `secrets/hue.app-key`
  (0400, uid 10001), `secrets/gh-token` (0400, the deploy user), `music/music.yaml` (the owner's list; step 12.3b.2), and `deploy.lock`
  while a deploy runs. Step 7 adds
  `watch.sh` and `backup.sh` with their units under `systemd/`, `backup.env` and the two ping addresses in `secrets/`.
  The backups and their markers are in `/var/lib/home-control-backup`.
- **Deploy** (owner, 2026-12-05): **no self-hosted runner is registered to this repo.** It is public, and a fork PR
  can bring its own workflow targeting any runner the repo has, which here would mean Docker (root) on a box shared
  with production services. v1 deploys with `scripts/deploy.sh vX.Y.Z`, run by the owner over Tailscale SSH:
  - it looks up the tag's image digests, runs `gh attestation verify oci://…@sha256:… --repo
    gregochr/home-control` for each, and writes the digests (never tags) into a compose override;
  - it keeps release state in `/opt/home-control/release.json` (current and previous digests), never in `.env`;
  - it runs `docker compose up -d`, records each container's RestartCount, then polls for up to 180 s and fails on
    `unhealthy`, `exited`, `restarting` or a higher RestartCount (the count is taken after `up`, because a recreated
    container starts again at 0); a failing `up -d` is a failed deploy too;
  - on failure it redeploys the previous digests from `release.json`; with no previous release it stops the new
    containers and fails loudly;
  - it holds a lock file, so two deploys can't overlap.
  Automating it later means a GitHub-hosted job on `v*` tags joining the tailnet with an ephemeral, tagged auth key
  and SSHing to a `deploy-home` user whose key is `command="/opt/home-control/deploy.sh",restrict`. Repository
  setting now: "Require approval for all external contributors" for fork PR workflows.
- **Dependabot:** since nothing deploys automatically, a merged update reaches the box only with the next release
  the owner tags. Auto-merge is still limited to the `maven` ecosystem (patch updates, and test-scope minor
  updates); `github-actions` and `docker` updates always need a person.
- **Self-healing** (no container gets the Docker socket):
  - inside each service: rediscovery, re-subscription, event-stream reconnects and resyncs;
  - the in-process watchdog (3.6) halts a wedged process;
  - `restart: unless-stopped` restarts a process that exits or halts, with Docker's back-off.
- **Alerting** is a dead man's switch, because a check that runs on the box can't report the box being down. A
  host systemd timer runs every 5 minutes and checks the services' liveness, their restarts in the last hour, and that
  `deck_sync_ts`, `sonos_sync_ts` and `hue_sync_ts`, read back from Companion's variables, are each under 5 minutes old, so
  a dead stream alerts even while the adapter keeps resending its cache.

  Only if all pass does it ping a [healthchecks.io](https://healthchecks.io) check, which alerts the owner privately when
  the pings stop. The backup's age has a second check, so that an overdue backup cannot hide a dead service. The ping
  addresses are secret files on the host, like the Hue key. The rules are in `docs/STEP-7.md` (2026-12-26). No health
  detail goes into public issues. `ci.yml` failures on `main` still open an issue through `ci-failure-issue.yml`, since
  those hold no house data.
- **Companion's bind:** the owner binds Companion to `127.0.0.1` (3.5); the web UI is reached through an SSH tunnel
  or `tailscale serve`. The alerting timer reads Companion's variables on `localhost`, so it is unaffected.
- **Logs:** JSON, with `room`, `command`, `device`, `client` and remote address fields; Docker's `local` log driver with
  rotation
  (10 MB × 5). Transitions are logged once each (H6a): a failed command at INFO (command, resource, problem type URI
  and client, never a value); the adapter's event stream down at WARN and back at INFO; the Hue key rejection and the
  Hue TLS rejection at ERROR when they start and INFO when they clear, with no key, certificate, bridge id or address.
- **Backups:** nightly, Companion's own full export with the host's `config.yaml`, release files and `music.yaml`
  (if there is one), checked, kept on the
  box and copied off it (`docs/STEP-7.md` §3). They **exclude** `secrets/`. Re-creating the Hue key takes a minute with
  the link button; `docs/SETUP.md` explains that and how to revoke the old key. The export holds the deck's
  serial and connection passwords, so it never enters this repo.

## 10. Build order

Step 4m (Sonos discovery over mDNS beside SSDP, `docs/STEP-4M.md`, ADR-0031) was added on 2026-12-13, after the
house network showed SSDP finding no speaker. It is built before step 9 (owner, 2026-12-13).

Step 12 (music sources, Apple Music first, `docs/STEP-12.md`) was brought forward on 2026-12-26: it is built before
liminal goes live and before CineLight (9h).

Step 13 (event history, `docs/STEP-13.md`) follows it, also before v1 (owner, 2026-12-27).

1. Parent POM, every gate, CI, Docker and compose skeleton, `platform-common` with `ResourceKey`. *(PR #1)*
1b. **Fixes from both reviews and SonarCloud, on PR #1 before it merges:**
   - **pom:** Pact provider artifact `spring7`; PIT in a `-Ppit` profile with targets and exclusions (8), and the
     `pit.coverage.threshold` property and `coverageThreshold` removed; enforcer `requireUpperBoundDeps` in place
     of `dependencyConvergence`; WireMock removed (okhttp `mockwebserver3` arrives with step 3); JaCoCo excludes
     `*Application`; the redundant Sonar report path removed.
   - **Rename** `platform-common` to `platform-core`, package `org.gregochr.home.platform.core`, including
     `PlatformArchitectureTest`, its Javadoc and the dependencyManagement entry; ArchUnit allow-list as in 2.
   - **CI:** PIT as its own parallel job (header comment and the "Verify (… PIT)" step name updated);
     `ci-failure-issue` on `main` failures; the image-build matrix job (empty until step 3, or skipped) with the
     permissions in 9; third-party actions pinned to commit SHAs; `pip install` with `--only-binary :all:` and
     pinned versions (fixes the three SonarCloud security findings on PR #1: S8541 twice in `ci.yml`, S7637 in
     `dependabot-auto-merge.yml`); Dependabot auto-merge limited as in 9; `security-scan.yml`'s header says
     NVD_API_KEY is an Actions secret only.
   - **Dockerfile:** the 9 layering, `HEALTHCHECK` and flags; base images pinned by digest.
   - **compose:** image digests with no `latest` fallback, log rotation, the long-syntax config bind with
     `create_host_path: false`, `SPRING_CONFIG_IMPORT` non-optional, the Hue key as a compose secret for hue-service
     only (no shared `env_file`), the 9 hardening, `stop_grace_period: 20s`, deck-adapter on 127.0.0.1.
   - **`config.example.yaml`** rewritten to the 4 schema (`home:` section, `seed-ips`, `ssdp-port`, `max-volume`,
     `tls.pin-sha256` only, `zones`, `scenes.*.group`); `.env.example` removed (images come from the compose override,
     §9);
     `.dockerignore` and `.gitignore` cover `secrets/`.
   - **Docs:** `docs/DEVELOPMENT.md` (the build ladder no longer says `clean verify` runs PIT; a `-Ppit` row in the
     gates table; NVD as an Actions secret only); `AGENTS.md` rule 4 also requires updating the committed
     `openapi.json`; the "group commands in order" rule rewritten as "per resource, with the Sonos topology
     read/write lock and the FIFO bridge limiter"; deliberate decisions added: three services, Pact plus OpenAPI,
     PIT per PR, no WireMock, process-only health, hue-java-client as reference only, no CORS and no browser
     clients, no self-hosted runner, no Docker socket in any container.
1c. **Spike on `dockermacmini`** (half a day, throwaway scripts, not merged; needs the owner for the Sonos app and
   the bridge). Results go into 1, and steps 2–7 start only after it:
   - curl the bridge over TLS, record the chain and CN, and measure the 429 thresholds;
   - SOAP `GetZoneGroupState` against one speaker;
   - SUBSCRIBE from a `network_mode: host` container and receive a NOTIFY on :3400 through ufw;
   - SSDP from the fixed source port through ufw;
   - POST a Companion custom variable, with and without the admin password set; find Companion 5.1's time
     variable for the `*_sync_ts` feedbacks, and check the timer can read a custom variable back over HTTP;
   - answer open question 7.

   **Done 2026-12-05.** Results are in `docs/SPIKE-1C.md` and folded into 1, 3.4, 3.5, 5.5, 5.7, 6.2, 6.3, 6.5
   and 7.
2. The platform modules, planned in `docs/STEP-2.md`, as four PRs:
   - **2a:** `platform-core` foundations: identity, problems, seams, liveness and the watchdog, the state store,
     the event log, the codec and schema, and the test-fixtures jar.
   - **2b:** `platform-core` commands: specs, the planner, queues and settling, outcomes, `Prefer: wait` parsing.
   - **2b.1:** platform amendments from the API review, before 2c: runtime `register`, `supersedeQueued`, the new
     problem types and `abandoned` outcome, and the optional client and time fields in `command` events.
   - **2c:** the starter: problem JSON, the filters (including the Host check and the body limit), the `/v1`
     endpoints and SSE (including a per-address cap), health, lifecycle, defaults.
3. hue-service, planned in `docs/STEP-3.md` as five PRs (3a.1 bridge client: TLS, HTTP, limiter, model, cache;
   3a.2 event stream, probe, reconciliation; 3b the service; 3c snapshot and restore; 3d operations and the first
   deploy), with the OpenAPI drift test, `openapi-diff` in CI (since 2026-12-08 against the latest final `v*` release,
   enforced from v1.0.0) and the starter's springdoc metadata (moved from
   step 2: they need a service's `openapi.json`). Then `docs/SETUP.md` (app key as a secret, ufw, Companion password,
   compose) and the first real
   deploy with `scripts/deploy.sh`. `docs/SETUP.md` also covers binding Companion to `127.0.0.1` (3.5), as an owner
   follow-up.
   - **Step 3 must** (from the API review): scene keys `<groupkey>_<scenekey>` (6.4); the overlap map and
     settling clear (6.2); `bridge/home` with `tlsFailed`, the legacy Signify `root-bridge` (the only root
     shipped; 6.5), and `catalogue-changed` (6.5, 3.4);
     all-off at `POST /v1/bridge/home/all-off` calling `supersedeQueued` per group (3.3); decimal brightness (6.1);
     one overall deadline per bridge call (3.3); snapshot and restore with the spacing limiter (6.6, 6.2).
   - **Hardware checks (step 3, Hue):** the bridge's maximum `dynamics.duration`; decimal brightness accepted and how
     it is rounded; whether the chain verifies against the legacy root, the newer root or both, per bridge;
     lights shared by an overlapping room and zone, and what each group's state shows; a toggle pair on a partly
     lit room; all-off with a transition; whether `GET /resource/light` mid-transition returns the current or the
     target value (a snapshot taken during a fade); a restore over several minutes on a room's lights; a
     per-light PUT during a dynamic scene and during an effect (does it stop them); the level a light comes back at
     when switched on after an off-with-transition.
4. sonos-service, planned in `docs/STEP-4.md` as 4.0 (shared HTTP, naming and test pieces moved from hue-service
   into `platform-core`), 4a (the `device` seam and the UPnP client's SOAP, XML and calls), 4b (discovery,
   subscriptions, the NOTIFY listener, probe and recovery), 4c (the service with every read-lock command), 4d
   (grouping, favourites, streams and the 5.4a sequence: every write-lock command), 4e (operations and the hardware
   session, with the owner) and 4f (hardware follow-ups, possibly empty). **The code side of 4e and 5d moved ahead of
   5c (owner, 2026-12-10, for hardware testing on 2026-12-11)**: one operations PR publishes, composes and deploys all
   three services, and `docs/FIRST-DEPLOY.md` is the runbook; the hardware checks themselves stay with the owner.
   - **Step 4 must** (from the API review): the `household/home` resource and `catalogue-changed` (5.1); the
     lock discipline of 3.3 (write lock only for a play's volume step, the regroup and the re-reads; every volume
     write under the read lock and the per-group volume lock);
     `playpause` via `GetTransportInfo` (3.3); the 5.4a sequence with per-member volume before regrouping and
     the resolved coordinator as `applied`; `updateReported` and `clearSettling` on every affected room after a
     topology change (5.4a); members validation (5.4a); stream URL validation, no https downgrade, DIDL writer
     (5.6); coalesced full reads and household pinning (5.7, 5.3); the cached favourites list (5.5); one deadline
     per speaker call (3.3).
   - **Hardware checks (step 4, Sonos; 4e, not before the owner is back on 2026-12-10):** order of
     join-while-playing against setting volumes first; per-member volume set before play; mp3radio with https; the
     coordinator after `group(to=X)`; the `GetTransportInfo` states (`TRANSITIONING` included); what a stream drop, a
     user pause and a source switch in the Sonos app each leave behind; a coordinator leaving a group; DIDL titles
     with special characters; how long the topology and coordinator locks are held across a play; household pinning
     with a second household present; playing the no-`res` favourites (Apple Music stations, "Essentials"); transport
     sent to a group member; whether a favourite's id survives reordering; how long an unplugged speaker takes to
     leave the topology; the initial NOTIFY against the SUBSCRIBE response; `SetVolume` on a fixed output; the mute
     checks (STEP-4 check 24: `SetMute` on a fixed
     output, whether a volume change unmutes, a stereo pair's or home-theatre set's mute, a grouped member's mute
     NOTIFY); and two **AirPlay** checks (owner, 2026-12-07): what the speakers report during an AirPlay session
     (transport state,
     `source`, track metadata, topology), and what group and volume commands (and transport) do during one. Until
     then AirPlay is labelled `source: airplay` and every command is allowed, its refusals mapped like any other.
     The STEP-4 review added: regroup settle time and cross-player lag; two SUBSCRIBEs with different callback
     tokens; a queued favourite with shuffle on and a full queue; the largest NOTIFY; and AirPlay 2 to two rooms
     picked separately. The full list, numbered, is in STEP-4 4e.
**H. Hardening** (owner, 2026-12-08), after 4d merges, so deck-adapter builds on code that meets the "get it
right" bar (CLAUDE.md) that the merged steps were not built to. Step 5b is built alongside H rather than after it
(owner, 2026-12-09); 5b's own timing uses the monotonic `Deadline` from the start, and anything H changes under it
is picked up when the later PR merges main in:
   - **H1:** zero open SonarCloud issues on `main` (nine when this was planned: seven S2699 tests without an
     assertion Sonar can see, one S1845 and one S8786).
   - **H2:** the open items in `docs/NITS.md` that concern behaviour are fixed, not swept: the `RoomStates.refresh`
     publish order, the unnamed null per-room cap, the untested shutdown order, the problem-type assertions, and
     the PIT survivors that point at untested behaviour; also more headroom where a shard sits close to its
     threshold (sonos-service `link`). Pure style stays for 7a.
   - **H3:** independent multi-lens reviews of the merged core (platform-core's command queues and HTTP
     exchange, the starter's filters, hue's bridge client and event loop, sonos's locks and link). Every
     behaviour finding is fixed, each with a test that fails without the fix.
   - **H4:** architecture checks that fail the build (owner, 2026-12-08), so the shape holds as services are
     added: ArchUnit `beFreeOfCycles` on every module's packages, an explicit `layeredArchitecture` for each
     service and the starter, a rule that clients (`deck-adapter` and later ones) use only `platform-core` and the
     services' public API, and `maven-dependency-plugin:analyze-only` with `failOnWarning` in the root pom
     (no used-but-undeclared or declared-but-unused dependencies). Built after H1, which also edits test trees.
   - **H5:** a design review against the platform's goals (owner, 2026-12-08), because the checks above only
     test the code against rules we wrote, not whether the rules and the structure are right:
     1. The decisions taken so far, scattered through PLAN, AGENTS and the STEP files, are written up as ADRs in
        `docs/adr/` (context, decision, options considered, consequences).
     2. Independent reviewers each take one quality: extensibility (what adding heating or a doorbell costs),
        coupling and cohesion, where mutable state lives and how it is guarded, failure handling across the
        system, testability, and what Apple Home or another client would need. Each answers with evidence from
        the code and recommends changes.
     3. A walking skeleton: a throwaway third device service (a simulated thermostat) built on the platform,
        noting every place it fights the platform. Nothing from it is merged.
     4. The findings become ADRs and PLAN changes (before 5c, now that 5b runs alongside H). A structural change is
        cheapest now, while only two
        services and deck-adapter depend on the platform.
     The outcome is `docs/H5-REVIEW.md` (30 decisions, 7 bugs). Its bugs are fixed as H2c.1 and H2c.2, and its
     before-5c decisions as H6a–H6e (§4 there): logging (D15), `online`/`gone` and the `home` rule (D1, D2), the
     platform-owned device sink (D3), the Sonos volume field (D4), and shared architecture and test rules with
     patience (D5, D6). 5c resumes after H6b, H6c and H6e, with the widened message pacts (D7, STEP-5).
     Before v1, each attached to the step that needs it:
     - before step 6: D8 (N services in the deck), D17 (grey-out and `*_problem`), D22 (typed OpenAPI, API.md);
     - step 8: D27 (artwork under `Accept: image/*`), folded into 8.0; D9 (a generic GET) moved to the hardening
       tail, since the admin app does not need it (owner, 2026-12-11);
     - in step 9's design: D13 (a platform ramp runner, per-spec settle), D23 (Hue `mirek`), D29 (snapshot
       ownership, an owner decision);
     - a hardening tail after 5c and before 7: D10 (the service SPI), D11 (naming into core), D12 (a service
       template and a Hue device seam), D16 (wake on recovery), D19 (PIT holes), D20 (a test seams ADR), D21 (system
       test, image smoke test, weekly full PIT), D24 (lock order), D26 (a `ProblemType` ADR), and D9 (a generic
       GET, moved from step 8);
     - **D31** (added by STEP-8, 2026-12-11), in the hardening tail but taken only when a second stream consumer
       arrives (the admin app with live updates, or Apple Home): extract deck-adapter's stream follower (its loop,
       session, resume and applier) into a `platform-client` module, rather than copy it (ADR-0029; done as STEP-13
       13a.2, ADR-0046);
     - owner decisions before the v1 tag: D18, D25 (D30 answered 2026-12-11: mute is in v1); D28 before any HomeKit
       (HAP) work.
   H runs as small PRs in the usual way; 5a's fixes proceed meanwhile, as they touch none of this code.
5. deck-adapter, with the first pacts, provider verification and the `pacts/` stale check (moved from step 2: until
   a consumer writes a pact there is nothing to verify, and "a missing pact fails" would break step 3).
   Planned in `docs/STEP-5.md` as 5.0 (hue's SSE parser, body subscriber and jittered backoff move into
   `platform-core`), 5.1 (an empty body is no body, so no bodyless `POST` gets 415), 5a (the module, the SSE client
   and the per-service mirror), 5b (the variables and the Companion push), 5c (a Pact compatibility spike, then
   pacts, provider verification and the services' bodyless-request tests; the pacts and provider verification are
   built, 5c.2) and 5d (operations, the rollback fix for an
   added module, the first deploy and the hardware checks, after 4e).
   **Hardware checks (5d, with the owner):** what Companion's Generic HTTP module sends for a bodyless `POST`
   (expected: no `Content-Type`, no `Origin`, and the configured `X-Client-Id`), and that its `Host` passes the Host
   check (3.5); every button endpoint answers 202; the longest variable name works in Companion; end-to-end latency;
   Companion restarted and stopped; a service restarted; the adapter stopped (keys grey within about 95 s); a burst of
   presses; a failed adapter deploy and its rollback; a variable created late; the mute key lights and clears with the
   speaker. The full list, numbered, is in STEP-5
   5d.
6. `companion/` layout and variables for the Mini, `docs/API.md` (including the statements of 3.7). The public repo
   gets only a **placeholder Companion export template** (connections and custom variables, no buttons) and a
   proposed layout in its README for the owner to confirm in 5d; the real export stays in the private backup (9).
   Detail in `docs/STEP-6.md`.
7. Alerting timer and heartbeat, backups; real-device smoke tests on `dockermacmini` (needs you). Built after 8 and
   9, so the smoke tests cover them too. Planned in `docs/STEP-7.md` (2026-12-26): the alerts (7.1) and backups (7.2)
   need nothing from 9h, so they are built while CineLight waits; the smoke tests (7.3) stay last.
   7a. **Nit sweep**, the last step before v1 is tagged: every open item in `docs/NITS.md` is fixed, or closed with
   a written reason (owner, 2026-12-07). Nits never block a merge before then; must-fix and should-fix findings
   always do.

**Also in v1** (owner, 2026-12-07: steps 8 and 9 were planned for after v1 and are now part of it). They keep their
numbers; v1 is built in the order 4, 5, 6, 8, 9, 7, 7a, so the smoke tests (7) and the nit sweep (7a) come last
and cover everything:

8. **Admin screens**, a separate client app (`admin-app`), never part of a service. Mockups of four screens exist
   (devices, discovery and keys, commands and health, favourites and scenes); they are design input only and are not
   committed. The services reject browser origins (3.5), so the app has its own origin and reads them server-side:
   `GET /v1/state`, `GET /v1/catalogue`, `GET /v1/commands` and health. It has no login; the tailnet ACL is its
   access control (ADR-0014). Editing key overrides from the UI would need a config write API; until then it shows
   YAML to copy. Any write API needs authentication first.
   - **In v1 the admin app is read-only and stays inside the LAN/Tailscale boundary** (default taken 2026-12-07,
     confirmed by the owner 2026-12-08): no config write API, so it needs no auth beyond the boundary the services
     already rely on. **Narrowed on 2026-12-11** (owner, ADR-0022): it listens on `127.0.0.1:8784` only, enforced at
     startup by `BindCheck`, never on the Tailscale address, and the owner reaches it through `tailscale serve` or an
     SSH tunnel, never Funnel (3.5). A write API, and the auth it needs, stay after v1.
   - **Planned in `docs/STEP-8.md`** (plan v2; every open question confirmed by the owner on 2026-12-11) as seven
     PRs, in this order:
     - **8.1** `pinned` in both catalogues (5.1, 6.1), first;
     - **8.0** the artwork proxy in sonos-service, after 8.1. H5 D27 is folded in: the starter writes every problem as
       problem JSON whatever the `Accept`;
     - **8a** the module, its settings and `BindCheck`, the service client and readers, the security headers, the
       Devices page, the first pacts and the deploy wiring, in parallel with 8.1. Outside the module: the starter's
       filters move down one place, successful GETs are logged at DEBUG, and platform-core gains `json` and
       `http.BaseUrl` (2);
     - **8b** Discovery and keys, and **8c** Commands and health, after 8a;
     - **8d** Favourites and scenes, and art through the app's own relay, after 8a and 8.0;
     - **8e** checks with the owner after the release that carries 8d.
   - **Pages** are rendered on the server with Mustache and no JavaScript, read from the services when they are
     rendered rather than from the event streams, and the Devices and Commands pages refresh themselves every 15 s
     (ADR-0029).
   - **H5 D9** (a generic `GET /v1/{kind}/{key}`) is not needed by the admin app, which reads `/v1/state`; it moves to
     the hardening tail (owner, 2026-12-11).
   - **Artwork proxy** (8.0, ADR-0030; 5.1, "Artwork"). `GET /v1/favourites/{alias}/art` and
     `GET /v1/rooms/{room}/art` on sonos-service, permanent `/v1` API for any client (owner, 2026-12-11): the service
     fetches the album art (the favourite's or the now-playing track's `albumArtURI`, which is a path on the speaker
     or a URL) and serves the image itself, so browser clients never talk to a speaker and no speaker address or
     media URI leaves the service (3.5). It has a cache (bounded entries and bytes, keyed by the source speaker and
     the art id, expiring), a response size limit, a content-type allowlist (`image/jpeg` and `image/png`; WebP is
     not accepted in v1, and 8e.3 records whether speakers send it) checked on the bytes as well as the header, with
     bounded dimensions, an overall deadline per fetch, and **no SSRF**: it fetches only from the household's known
     speaker addresses (a speaker-relative path, or a URL whose host is a known speaker), never a URL a client or a
     favourite names elsewhere; anything else gets no art. No art is 404 `not-found` with `reason: no-art`.
9. **Curved ramps, then liminal and CineLight move onto the services.** See 11, questions 9 and 10.
   - **Planned in `docs/STEP-9.md`** (plan v4; reviewed through two lenses and three refuter passes; every open
     question answered by the owner on 2026-12-15). Its first PR, 9.0, aligned this step, 3.2, 3.4 and 6.1 with it,
     and amended ADR-0004, ADR-0021 and ADR-0027 and added ADR-0033 ("Long-running commands"). The classes, PRs and
     tests are in STEP-9. CineLight's webhooks will come from CineFilm (phase 6) in Plex's format, since Plex is
     retired.
   - **Deliberate changes of 2026-12-15** (step 9.0, each with its reason):
     - **"A ramp that changes nothing is 400" is kept** for what intake can see (`from` given and equal to `to`, with
       no mirek change), and **gains a run-time case**: a defaulted `from` that turns out equal to `to` is known only
       after the 202, so that ramp sends no point, waits until `endAt`, applies `thenOff` if asked, and succeeds with
       `noop`. liminal's dusk fade on lights already off relies on it (STEP-9 2.1, OD3).
     - **A Sonos outside volume change rebases** the ramp, as a nudge does, instead of cancelling it (owner, OD1,
       taking the plan's recommendation): a volume set from outside is treated as the same adjustment as a nudge
       (O2), so it moves the fade rather than ending it. A Hue outside change still cancels
       (`external-change`). The cancellation rule below and ADR-0021's Decision say so.
     - **CineLight's credits timing** (11, question 9) is replaced: CineFilm sends Plex-format webhooks, and the
       restore runs on `media.scrobble` at the credits marker, so CineLight no longer times anything itself (OD9).
     - **The curve maths is in `platform-core`, the scales in the services** (a refinement of H5 D13, below).
     - **liminal and CineLight have no users** (owner, 2026-12-15), so each moves onto the services as soon as the
       endpoints it needs exist, with no cut-over and no compatibility period: CineLight needs only what exists
       today (recall, snapshot, restore, catalogue), and liminal moves after the release that carries the ramps.
     - **The "minimum interval, with 400 outside" bound is replaced** (2026-12-15, STEP-9 2.1, 2.2 and 2.6) by
       `durationMs` of at least 1,000 ms, the 500 ms floor per device (the gap on Sonos, the transition on Hue) and,
       on Hue, the interval measured by the bridge-wide budget: between them they bound how often a ramp calls a
       device, so a separate minimum interval would only duplicate them.
   - **Ramps belong to the services** (owner, 2026-12-05). A fade is one resource's desired state over time, so
     every client gets the same curve, and only the service can settle a ramp against other commands. The service
     keeps no durable ramp state (below).
   - **API.** `POST …/ramp` on a Hue room or zone and on a Sonos room (a Sonos ramp sets every room of the room's
     group, each at its own cap): `{"rampKey","curve","from"?,"to","mirekFrom"?,"mirekTo"?,"durationMs","startAt"?,
     "thenOff"?}`. `from` and `mirekFrom` default to the current value, read when the ramp starts (on Sonos the
     addressed room's volume; a Hue `mirekFrom` from the group's reported `mirek`, and a ramp with none fails at
     start, `conflict` with `reason: no-mirek`). `DELETE …/ramp` cancels. There is **no client-supplied point list**:
     only the named curves below, so each is specified exactly. The field rules, the bounds and the problems are in
     STEP-9 2.1 and section 3.
   - **The curves** are liminal's, reproduced exactly, with golden tests against
     `DuskLightFadeStepCalculator`, `SleepService.buildRampSchedule` and `AlarmJob.volumeAtStep` (as JSON fixtures
     generated from liminal's own code, not a port: STEP-9 section 5). A runner sends points through the resource's
     queue, in an **internal lane** (below), not as ordinary commands. Points are chosen **where the value crosses
     each quantum**, by inverting the curve, not at equal time steps.
     - **The 500 ms floor is per device** (2026-12-15, STEP-9 2.2). On Sonos it applies to the **gap** between
       points: a short gap pushes later points, as liminal's `max(500, …)` does. On Hue it applies to the
       **transition** of each call and never moves a point's offset. Where the rules below say "each point's
       transition is the gap to the next point, at least 500 ms", a Hue call is resampled instead (Runner, below):
       it aims at the curve's value at its next call, with `transitionMs = max(500, next − now)`.
     - **A fractional `from`**: the levels are the whole quanta strictly between `from` and `to`, then `to`. For an
       integer `from` this is liminal's `start − 1 … 1`, then off.
     - `cubic` (Hue brightness falling, liminal's "advanced" dusk curve): `b(p) = from × (1 − p)³` for progress
       `p` in [0, 1], so the point for each lower level `b` is at `p = 1 − (b / from)^(1/3)`. `linear` falling:
       `p = 1 − b / from`. The quantum is one step of the bridge's 1–254 scale (100/254 %, about 0.39 %): one point
       for each level from `from` minus one quantum down to one quantum, each at `offset = round(p × durationMs)`,
       with a final off point at `durationMs`. Each point's transition is the gap to the next point, at least
       500 ms, and the last (off) point's is 3 s.
     - **Colour temperature** is linear in progress whatever the brightness curve: `mirek(p) = round(mirekFrom +
       p × (mirekTo − mirekFrom))` (liminal's dusk fade runs 222 to 500).
     - `logarithmic` (Sonos volume falling): `v(p) = from × e^(−4p)`; points are every whole level `from − 1` down
       to 1 at `p = −ln(v / from) / 4`, keeping only levels with `p < 1`, then 0 at `p = 1`; the gap to a point is
       `round((p − pPrev) × durationMs)`, at least 500 ms. Above `from` ≈ 54.6 the lowest levels fall past `p = 1`
       (from 60, level 1 is at `p` ≈ 1.024), so they are dropped and the ramp steps from the last kept level straight
       to 0 at the deadline; nothing is ever scheduled after it. Tests cover `from` 60 and 100, and the golden test
       compares those cases with liminal's calculator (a difference goes to the owner). `linear` falling volume: 2-point
       levels (`from − 2`, `from − 4`, … above 0, then 0), at
       equal gaps of `durationMs / number of levels`.
     - `wake` (Sonos volume rising, liminal's alarm): `range = |to − from|`, `minutes = floor(durationMs / 60000)`,
       `steps = max(1, min(range, minutes))` (so a ramp under a minute is one step at `durationMs`, not a division
       by zero; 2026-12-15, STEP-9 2.2), the gap is
       `durationMs / steps`, and the value at step `i` (1 to `steps`) is `from + (range × i + steps / 2) / steps`
       with integer division, so the last step lands exactly on `to`. **The lights glide** (owner O3): a Hue point
       at each of those levels carries a transition equal to the gap, so brightness moves smoothly between the
       same levels instead of stepping. A Hue `wake` counts its range in **whole percent**, so it lands on the same
       levels as the volume ramp it mirrors. The first call sends `on: true`, and every call carries it until one
       carrying it lands; after that no call sends `on` (2026-12-15, STEP-9 2.6: a first call that failed or was
       skipped must not leave the ramp dimming lights that are off).
     - `linear` **goes either way** (owner O21, 2026-12-08: a straight ramp up as well as down belongs in a minimal
       yet complete API; CineLight or the deck can bring a room up over minutes without a scene). `v(p) = from +
       p × (to − from)`, so the point for each level strictly between `from` and `to`, and `to` itself, is at
       `p = (v − from) / (to − from)`, at `offset = round(p × durationMs)`. Falling keeps the rules above, for Hue
       and for Sonos. Rising mirrors them:
       - **Hue brightness** steps by one quantum of the 1–254 scale, with each point's transition the gap to the
         next (at least 500 ms) and the bridge-wide ramp budget resampling as for every Hue ramp. When the group
         is off, `from` defaults to 0 and the first call sends `on: true` (until it lands, as for `wake`). Colour
         temperature follows the mirek rule above. A linear ramp with `from` equal to `to` and a mirek change is a
         colour-only ramp, with a point at each whole mirek.
       - **Sonos volume** steps by 2 levels (`from + 2`, `from + 4`, …, then exactly `to`) at equal gaps of
         `durationMs / number of levels`, each room capped at its own maximum.
       - Rising `linear` has no golden test, since liminal has no such curve. Its tests check the formula: the point
         count, monotonic offsets, the 500 ms floor, the first point's `on: true`, and the last point landing exactly
         on `to` at `durationMs`.
     - **Every curve goes either way, on either device** (owner O22, 2026-12-08). liminal dims lights at night and
       brightens them at wake, and its alarms raise or lower the volume depending on the alarm type, so a minimal yet
       complete API gives every curve both directions:
       - **A general `to`.** Every curve runs from `from` to `to`; the formulas above are the case `to = 0`.
         Write a curve's falling shape as `f(p)`, with `f(0) = 1`, for example `(1 − p)³` for `cubic` and `e^(−4p)`
         for `logarithmic`.
         - Falling: `v(p) = to + (from − to) × f(p)`, and a point for a level `v` is at
           `p = f⁻¹((v − to) / (from − to))`.
         - Rising is the falling ramp from `to` down to `from`, played backwards: `v(p) = from + (to − from) ×
           f(1 − p)`, and a point for a level `v` is at `p = 1 − f⁻¹((v − from) / (to − from))`.
       - **The end step.**
         - Where a falling curve's last step is a jump to `to` at `p = 1` (`logarithmic`'s levels past `p = 1`), the
           rising one's first step is the mirror jump at `p = 0`, to the first level the curve reaches.
         - `wake` steps the same way downwards, with the same positive `range = |to − from|` and `steps`: the value
           at step `i` is `from − (range × i + steps / 2) / steps`, so the last step lands exactly on `to`.
         - `linear` is as above.
       - **Either device.** Every curve works on Hue brightness and on Sonos volume. The quantum is one step of the
         bridge's 1–254 scale for Hue and one volume level for Sonos, except `linear` on Sonos, which keeps liminal's
         2-level steps. The defaults are unchanged: liminal's dusk fade is `cubic` on Hue and its sleep fade is
         `logarithmic` on Sonos.
       - **Lights on and off.** A Hue ramp that starts with the group off starts at 0, and its first call sends
         `on: true`, repeated until a call carrying it lands. A ramp with an explicit `from` that starts while the
         group is off sends `on: true` at `from` on its first call, with a 0 ms transition, then follows the curve. A
         Hue ramp falling to 0 ends with the off point as above. `thenOff` still turns off, or pauses, at any `to`.
       - **Tests.**
         - Golden tests against liminal's calculators for the cases liminal uses today.
         - For every curve, in both directions and on both devices: offsets are monotonic, there is the 500 ms floor,
           the first point turns the lights on, and the last point lands exactly on `to` at `durationMs`.
         - **Mirror tests**, only for the curves whose points sit where the value crosses each quantum: `cubic`,
           `logarithmic`, and `linear` on Hue. Between the same two levels, a level's rising offset is `durationMs`
           minus its falling offset, within 1 ms for the rounding of `round(p × durationMs)`.
         - `wake` and `linear` on Sonos step at equal time gaps with integer rounding, so their rising and falling
           levels differ: from 0 to 5 over two minutes, `wake` sends 3 at 60 s going up but 2 at 60 s going down.
           They are tested against their own formulas, in each direction, and not mirrored.
       - A ramp that changes nothing is 400 `invalid-request`, when intake can see it (`from` given). A defaulted
         `from` that turns out equal to `to` at run time succeeds with `noop` at `endAt`, after `thenOff` if asked
         (deliberate addition, 2026-12-15, above).
   - **Cancellation.** Any other command in the ramp's family on the same resource **cancels** the ramp, recorded as
     `cancelled` with a `cancelReason` (`replaced` by another ramp, `deleted`, `overridden` by a command, `all-off`,
     `external-change`, `paused`, `device-offline`, `resource-gone`) and, where a command caused it, `byCommandId`
     (3.2). A ramp's **own** points never cancel it. An all-off, a command on an overlapping group, a play with
     `volume`, and a **Hue** outside change (`on: false`, a scene appearing, or brightness outside a band around the
     last two values sent) all cancel. **A Sonos outside volume change rebases** the ramp, as a nudge does, on the
     ramp's room or a member (owner OD1, 2026-12-15: changed from "an outside change cancels", which this list said
     for both devices). A volume inside the band of the last two values sent is the ramp's own.
     - **`device-offline` and `resource-gone`** (added 2026-12-15, STEP-9 2.8). While a device reports
       `online: false` no point is sent and the absolute schedule keeps running; when it returns, the next point
       is resampled onto the curve. An outage that outlasts `endAt + 60 s` ends the ramp `cancelled device-offline`,
       and a resource that becomes `gone` ends it `cancelled resource-gone`. A failed point is not retried (the next
       resamples); a failed end is retried until `endAt + 60 s`, then the ramp is `failed` (`failedStep: ramp/end`,
       or `ramp/pause` for a Sonos `thenOff`).
     - **A ramp is cancellable from the moment it is accepted**, while its command is queued or resolving as well as
       once it runs, and an override's own call always lands after any point of the ramp it cancelled (STEP-9 2.3).
       The full table, with where each rule lives, is STEP-9 2.4.
     - **Sleep ramp and a volume nudge: rebase** (owner O2). A volume up or down during a falling volume ramp
       doesn't cancel it: the ramp continues the same curve from the nudged level to its end, and still pauses at
       the end.
     - **Pause ends the volume ramp** (owner O4), whether pressed on the deck or in the Sonos app, as does a source
       switch in the Sonos app. So does a **drop**: on hardware a drop and a user stop look the same (5.6), so any
       stop ends the volume ramp (owner, 2026-12-16). The light fade continues and ends **off** (`thenOff`);
       liminal no longer restarts the stream after any stop. liminal's dusk fade must also end with the lights off (owner O6), which its code doesn't do
       today.
     - A new ramp on the same resource replaces the old one (`replaced`) when the new one is installed; until then
       the old one keeps running. Of two ramps on overlapping groups, the older by acceptance sequence is replaced.
   - **Outcomes and state.** A ramp command returns 202; `Prefer: wait` waits only until the ramp has started, and
     answers 202 `running` with `Preference-Applied: wait` (3.2), never the end of the fade. The command stays
     `running` until its final outcome: `succeeded`, `cancelled`, `failed`, `superseded` (still queued when a
     covering command came) or `abandoned` (shutdown), one `command` event at the end. The ramp's points are
     **internal**: they enter neither the outcome buffer nor the event ring, so a 30-minute fade doesn't flood them.
     Progress shows as the `ramp` member of the resource's state (3.4: `commandId`, `rampKey`, `curve`, `from`, `to`,
     `mirekFrom`, `mirekTo`, `durationMs`, `startAt`, `endAt`, `thenOff`, `state`, `failures`, `lastProblem`),
     required and nullable, so liminal's progress display follows `state` events. `from` and `mirekFrom` there are
     always the **resolved** starting values, also when the request left them to default; after a rebase, `from`,
     `startAt` and `durationMs` describe the rebased curve.
   - **Resume after a restart** (owner O10). The schedule is a pure function of the curve, the resolved starting
     values and `startAt`, and the service keeps no durable ramp state. A client that sees the service's `epoch`
     change posts the same ramp again with the same `rampKey`, the **original `startAt`** and the **resolved `from`
     (and `mirekFrom`)** it saw in the ramp state, because defaulting them now would read the half-faded current value
     and restart the curve from there. So a ramp whose `startAt` is already in the past must carry `from` (and
     `mirekFrom` when it has `mirekTo`), else 400 `invalid-request`. The service jumps to the right point on the
     curve, or applies the end state at once if the ramp should already be over (including `thenOff`). The same key
     twice without a restart, with an identical body, is a no-op that answers 202 with the existing `commandId`; the
     same key with a different body is a new ramp, which replaces the old one when installed. Tests: a cubic fade
     from 100 % resumed halfway continues at 12.5 %, not from the current value; a past `startAt` without `from` is
     400.
   - **Where the code lives** (H5 D13, refined 2026-12-15; STEP-9 2.2 and 2.3; ADR-0021 and ADR-0033).
     - **The curve maths is device-free and in `platform-core`** (a new `ramp` package: each curve's shape, its
       inverse, and placing points by units; pure, Spring-free, no clock, no device). **Each service defines its own
       `Scale`**: what a unit is, the device's range, and `linear`'s and `wake`'s steps (Hue brightness in
       hue-service, Sonos volume in sonos-service). D13 said "the curves stay in the services"; this splits the curve
       code along §2's line instead (the platform holds no device knowledge), because both services need the same
       arithmetic and two copies would trip Sonar's duplication gate. It is a deliberate refinement, recorded in
       `docs/H5-REVIEW.md` under D13, not a reading of D13.
     - **The runner is in the platform** (D13): one `RampRunner` per service on the `Scheduler` seam, built by the
       starter only when the service supplies a pacing policy (`RampPacer`), with a pure watch hook per service for
       outside changes (`RampWatch`). Hue's pacing is the bridge-wide budget below; Sonos's is the curve's own
       schedule.
     - **The queue installs the ramp.** The ramp command's executor resolves and validates and makes no device call;
       it returns a long-running outcome (`Ongoing`), and the queue installs the ramp in the same critical section
       that ends the command's run. The first device call is the ramp's first point.
     - **Points run in an internal lane of the resource's queue**: on the resource's worker, in queue order with user
       commands, never in the outcome store, the event ring or `GET /v1/commands/{id}`, never pending, never counted
       towards the 16-entry bound, and never combined or superseded.
   - **Runner.** A ramp outlives the 30 s `max-run` (3.3), so its schedule is the runner's, not a command's, with:
     - an absolute schedule from `startAt` on the monotonic ticker (not sleeps; `startAt`, a wall instant, is turned
       into a ticker reading once, by `RampClock`, a named wall-clock owner, ADR-0027), and each call's value and
       transition computed when it is sent, so a late point doesn't drift;
     - **one bridge-wide budget for all Hue ramps.** The bridge takes one group call a second (6.2) and each room is
       its own call, so rooms can't step at the same instant and a point per room per second would overrun the
       limiter. So the Hue ramp scheduler owns the ramp share of the limiter: at most one ramp call per limiter slot (a
       slot is one group-class call, 1 s of spacing),
       taken only when no command is waiting in the FIFO, so a user command waits at most one slot behind a ramp.
       A ramp call holds the budget only from its limiter `acquire` until its call ends, so a ramp whose queue is
       blocked behind a slow command holds none.
       It serves the active ramps round-robin, and a ramp's call is **resampled** when its slot comes: the target is
       the curve's value at the ramp's next expected slot, and the transition runs until then (at least 500 ms; the
       next slot is measured from this ramp's previous call, so busy user commands lengthen each glide). Points that
       never get a
       slot are skipped, not queued, so with three bedrooms each glides in roughly 3 s steps and still ends exactly
       on the curve's end. A ramp whose remaining time is shorter than its next slot sends the end value with the
       remaining time as its transition. Sonos ramps have no shared limiter and keep their own schedule.
       Tests: three concurrent Hue ramps never exceed one call a second in total; each ends on its end value at its
       `endAt`; a user command during the ramps waits at most one slot;
     - **chords** when a gap exceeds the bridge's maximum `dynamics.duration`: a long gap is split into consecutive
       transitions, each within the maximum, with intermediate values taken from the curve;
     - ramp state held under the resource queue's lock, so cancelling and the next point can't race, and published
       with the queue's view as an immutable snapshot, so a lock-free reader never sees it half-changed;
     - a **liveness check** in the `LivenessRegistry` (the runner has woken within its due time plus 30 s), and a
       shutdown order that stops ramps before the queues drain: the runner stops first, and every ramp ends
       `abandoned`, as a running command does at shutdown;
     - **bounds**: `durationMs` from 1,000 ms up to `home.ramps.max-duration` (default 4 h) and a `startAt` at most
       `home.ramps.max-lead` ahead (default 1 h), with 400 outside them; a maximum number of active ramps
       (`hue.ramps.max-active` 8, `sonos.ramps.max-active` 16), checked when the ramp starts, so a ramp over it fails
       `conflict` with `reason: ramp-limit` (2026-12-15, STEP-9 2.9: it depends on state, so it is an outcome, not a
       400). `transitionMs` itself stays capped at the bridge's maximum.
   - `thenOff` (Hue: lights off at the end; Sonos: **pause** at the end).
   - **Hardware probes (before 9c and 9d, owner): done 2026-12-16.** `MAX_TRANSITION_MS` is 6,000,000 (6.1); a
     group read mid-transition returns the target; `grouped_light` takes mirek; a drop and a user stop look the same,
     so any stop cancels a Sonos ramp (5.6, owner 2026-12-16).
   - **Hardware checks (step 9, after the release):** the curves against liminal's calculators on the real devices;
     the wake glide; the shared Hue ramp budget with several bedrooms ramping together (smooth enough at ~3 s steps);
     the Hue and Sonos watch bands; the `thenOff` pause; a restart mid-ramp and a re-post.
   - **Hardware check 2 (9f, 2026-12-18): the Hue watch cancelled a wake ramp on in-flight reports; fixed.** The bridge
     reports a long transition's target at once and then values from along it, which lag by most of a glide, and the
     watch judged a report by the last two aims only, so a wake ramp (a call and a minute-long glide every minute)
     cancelled itself as `external-change` when its third call landed. The watch rule is now a window in time: a
     brightness is the ramp's own if it lies within the band of the aims still reportable (each aim stays reportable for
     its own transition, at least 3 s, after it lands), the aim before each of them, the last aim landed and every
     aim in doubt (STEP-9 2.6). A value two glides stale
     is still an outside change. Sonos is unchanged.
   - **F9-1 (9f, 2026-12-19): a Sonos ramp with an explicit `from` left the room at its old volume until the curve's
     first level; fixed.** A stepped schedule has no point at its origin, so nothing was written until the first level
     crossed (seconds into the ramp), and then the room dropped or jumped to the curve. `SonosRampPacing` now makes a
     ramp that has not been called due at its origin, which writes the start level (`from`) at once to the room and
     every tracked member, unless the first point is within the 500 ms floor of the origin (that point is then the
     first call). The watch's before span covers the level every tracked room had before the ramp, so a late report of
     any room's old level after the start write is not taken for an outside change. The platform schedule and Hue are unchanged.
   - liminal fixes to make as it moves: its sleep fade cancels the final "off" step, so the lights stay at about
     1% (owner: a bug, they should turn off); one speaker plays into its existing group (fixed by `members`, 5.4a);
     pausing in the Sonos app during a sleep ramp is undone as if it were a drop (fixed by O4 above).
   - **CineLight** sends no ramp in v1. It moves onto hue-service's recall, snapshot, restore and catalogue, driven
     by CineFilm's Plex-format webhooks, and restores on `media.scrobble` (11, question 9; STEP-9 section 4). Its
     recall or restore cancels a liminal ramp in the same room (`overridden`), which is the intent.

10. **Relative Hue brightness for dials** (owner, 2026-12-21), planned in `docs/STEP-10.md` and decided in ADR-0036:
    `POST …/brightness/up` and `/brightness/down` on rooms and zones, sent to the bridge as a `dimming_delta`. It also
    adds `carriesOver`, so a step holds no state it only assumed (3.4), and makes a restore settle on apply (6.6). One PR, then a hardware check with a
    real dial.

11. **Radio that survives cut connections** (owner, 2026-12-22), planned in `docs/STEP-11.md`, decided in ADR-0037:
    sonos-service learns a radio favourite's address from the speaker, pulls the stream itself and joins a new connection
    to a cut one inside the speaker's buffer. No station is configured. Probes first, then two PRs (11a, 11b).

**After v1.** Ideas kept for later, lowest priority last, are in `docs/BACKLOG.md` (adaptive lighting, 2026-12-09).
A post-v1 idea from step 8, not built: a service-side `durationMs` on each command outcome, so a client such as the
admin app's Commands page can show how long a command took without a wall clock of its own (STEP-8, 8c).

## 11. Open questions

1. ~~Is `dockermacmini` the target?~~ Yes: Ubuntu 24.04, x86_64, Companion installed, the Mini connected.
   It's on the same LAN as the speakers and the bridge (owner, 2026-12-05); the spike confirms multicast reaches it.
2. ~~Original square Hue bridge or Bridge Pro?~~ The square bridge, v2 (BSB002) (owner, 2026-12-05). The spike
   found its leaf issued by the legacy "root-bridge" CA; only that root ships, verified against this bridge's leaf on
   2026-12-06 (6.5), with an SPKI `pin-sha256` as the fallback.
3. ~~Which Sonos rooms, Hue rooms, zones, scenes and favourites?~~ **All of them** (owner, 2026-12-05). The
   services expose the superset of what the devices have, and each client decides what it uses:
   - the deck uses one Hue zone and one Sonos room, named in its `deck.variables`;
   - CineLight uses the lights of the room its screen is in;
   - liminal uses the lights and speakers of the rooms it plays in.

   **Favourites:** any Sonos favourite must be playable, and the owner adds more over time. That includes Apple
   Music stations and artist "Essentials" playlists. These are container or shortcut favourites without a plain URI
   (spike C3), so step 4 must play them, not just the radio streams.

   **What this changes, for the step 3 and step 4 plans:**
   - **Discovery, not configuration.** Rooms, zones, scenes and favourites are discovered from the devices. Their
     keys are derived from device names (lowercase, non-alphanumerics to `_`, for example `guest_room`), with
     optional config overrides that pin a key or rename one. §4's maps become those overrides.
   - **Renames.** A key derived from a name changes if the room is renamed in the Sonos or Hue app. So the service
     logs the change, and an override that pins a key by device id keeps it stable (3.1). A future HomeKit bridge
     and any client that relies on a key should pin it.
   - **Listing.** Favourites and scenes are listed in `GET /v1/state` (or a list endpoint), so a client can offer
     new ones without a config change.
   - **Names.** The real names stay out of the repo. `config.example.yaml` keeps placeholders.
4. ~~Rename the folder from `streamdeck` to `home-control`?~~ Yes (owner, 2026-12-05). It's done at a phase
   boundary, because it moves the working folder, the agent worktrees and Claude's per-project memory. The owner
   reopens the session in the new folder.
5. ~~Public repo?~~ Yes.
6. ~~Sonos Connection Security?~~ UPnP on, Authentication off (owner, 2026-12-05), as the local API needs. If a
   Sonos update or the owner changes either, the rooms show `apiDisabled` (5.7).
7. ~~Is `ufw` installed and active on `dockermacmini`?~~ Installed, but **inactive** (spike A1). It is required
   (3.5), so enabling it, with rules for SSH and the box's existing services first, is a planned owner change made
   before step 3's first deploy.
8. ~~Which external heartbeat service for alerting?~~ healthchecks.io (owner, 2026-12-05).
9. ~~What do liminal and CineLight really need?~~ Read from their code on 2026-12-05 (CineLight from GitHub
   `master`, since the local copy was stale).
   - **CineLight** recalls one start scene or one stop scene per Plex event, with a 10 s transition. It sets no
     brightness or colour temperature and doesn't use Sonos. **Its intent goes further** (owner, 2026-12-05): over
     the closing credits the room should fade back to how it was before the film, not to a stop scene. That needs
     the snapshot and restore of 6.6. When it moves (step 9) it snapshots on a film's first `media.play` (never on
     resume, or it would capture "movie night"), and only if the group's `activeScene` isn't its start scene and its
     own previous restore isn't still fading, so an autoplayed episode, a film restarted another day or a second
     film doesn't replace a good snapshot with movie night. On `no-snapshot` it recalls its stop scene. It also
     reads scenes (with their room or zone and intended level), rooms, zones and the bridge's status. Covered by scene
     recall with `transitionMs`, `Prefer: wait` for its success or failure, `GET /v1/catalogue` for the rest, and the
     `bridge/home` state for the bridge's status. Its current client has no timeout, so a hung bridge blocks the Plex
     webhook; the services fix that.
     **Changed 2026-12-15 (owner, STEP-9 OD9 and OD6b):** the text that stood here had CineLight time the
     restore itself from Plex's credits marker and the playback position, re-armed on pause, resume and seek, because
     Plex sends no webhook when the credits start. Plex is being turned off, so that design is replaced:
     - CineLight's webhooks come from **CineFilm** (its phase 6), which sends Plex-compatible webhooks in Plex's
       multipart `payload` format to CineLight's existing `POST /plex` intake: `media.play`, `media.pause`,
       `media.resume`, `media.stop`, and `media.scrobble` **at the credits marker** (or at 92 % without one).
     - **The restore runs on `media.scrobble`**, with `{positionMs: viewOffset, durationMs: duration}` from the
       payload, so the room fades back over what is left of the film and the service does the arithmetic (6.6).
       CineLight reads no media server, holds no secret and times nothing itself.
     - **A pause during the credits follows OD6b:** a `media.pause` after the restore still recalls the stop scene
       (OD6), which cancels the fade-back; a `media.resume` after the restore does nothing, so the room is never
       dimmed again; a `media.stop` after the restore does nothing.
     - A per-playback skip flag from CineFilm ("Dim the lights" off) suppresses every call for that playback. What
       CineFilm's phase 6 must send is listed in STEP-9 section 4.
     - One snapshot per group (OD2, H5 D29): a second client's snapshot replaces CineLight's, documented.
   - **liminal** uses the Sonos cloud API today: it plays a stream on several speakers as one group, sets and
     reads group volume, pauses, reads "is it playing?" in three states (playing, not playing, couldn't ask) and
     restarts on a drop. On Hue it sets rooms' brightness and colour temperature with transitions. It ramps both
     itself, with curves whose shape matters (owner).
     - Covered in v1: `members` and `volume` on play (5.4a), every room of a group set to one volume, outcomes with
       `Prefer: wait`, `online`
       and 503 for "couldn't ask", events with the 15 s heartbeat, and long Hue transitions (6.1).
     - Also in v1 (step 9, rolled in 2026-12-07): curved ramps in the services, then liminal moves onto them.
     - Its cloud-only pieces (OAuth, household choice, sessions, signed webhooks) disappear. Its saved cloud
       player IDs map to RINCON UUIDs, to be checked on hardware when it moves.

10. ~~What did the client-needs additions get wrong?~~ **API review** (2026-12-05): six lenses (diff review, client
    contract, semantics and concurrency, ramps, security, evolvability) and a refuter, over the endpoints and rules
    added for liminal, CineLight and the admin screens. The answers are folded into §3 to §10 and listed in §12.
    **The owner chose** (O1 to O11):
    - **O1** Ramps belong in the services (step 9; part of v1 since 2026-12-07), with the curve shapes reproduced
      exactly.
    - **O2** A volume nudge during a sleep ramp **rebases**: the ramp continues the curve from the new level to its end
      and still pauses there.
    - **O3** A wake ramp steps the volume as liminal does today, and the lights **glide** between the same levels.
    - **O4** A pause (deck or Sonos app) during a sleep ramp ends the volume ramp; the light fade continues and ends
      off; liminal no longer restarts the stream on that pause. A source switch in the Sonos app is not a drop.
    - **O5** Named curves only, each exactly specified; liminal's calculators are golden tests.
    - **O6** liminal's dusk fade must end with the lights off (its current behaviour is a bug).
    - **O7** One Sonos play command carries `members` and `volume` (5.4a).
    - **O8** Setting volume on several rooms sets **every** room with `SetVolume`, each capped at its own maximum.
      No proportional group volume, so there is no group-volume reported field, no group rendering subscription and
      no group-volume family. The endpoint is `PUT /v1/rooms/{room}/group-volume`, which sets every room in the
      room's current group.
    - **O9** Keys follow names by default; keys clients rely on are pinned by device id in config; a rename of an
      unpinned key is logged; nothing is persisted at run time. State carries an opaque hashed `id`.
    - **O10** After a restart a ramp is resumed by the client re-posting with the same `rampKey`, original
      `startAt` and the resolved `from`/`mirekFrom` shown in the ramp state; the service keeps no durable ramp state.
    - **O11** Companion is bound to `127.0.0.1` and reached by SSH tunnel or `tailscale serve`. An owner change on the
      box.

    - **O20** CineLight's "before the film" snapshot is kept in hue-service memory, not as a scene on the bridge:
      nothing shows in the Hue app, a restart loses it (CineLight falls back to its stop scene), and the restore is
      one call per light (6.6).
    - **O21** (2026-12-08) `linear` ramps go up as well as down, for Hue brightness and Sonos volume (step 9): a
      straight ramp is standard and part of a minimal yet complete API.
    - **O22** (2026-12-08) Every curve (`cubic`, `linear`, `logarithmic`, `wake`) runs from `from` to `to` in either
      direction and on either device; a rising ramp is the falling one played backwards (step 9). liminal dims and
      brightens lights, and raises or lowers the volume, depending on the alarm.

    **Planner defaults the owner may override** (O12 to O19):
    - **O12** Joining an already-playing group: set each target room's volume (capped) before regrouping, then
      regroup, re-read, set the URI, play (5.4a).
    - **O13** All-off supersedes lighting commands queued on every group before it (3.3).
    - **O14** `deck_last_error` shows only the deck's own failures (7).
    - **O15** `Prefer: wait` on a command superseded by another returns 200 with its own `superseded` status,
      `intoCommandId` and the survivor's `finalStatus` (3.2).
    - **O16** A toggle pair on a partly lit Hue room cancels out with no change. Accepted, deliberately (3.3).
    - **O17** The public repo holds only a placeholder Companion export template; the real export stays private (10,
      step 6).
    - **O18** The Host check: any IP literal, `localhost` and names in `home.allowed-hosts` (3.5). This revisits the
      earlier rejection of a Host allow-list, which was rejected over DHCP changes; IP literals remove that
      objection.
    - **O19** A Hue scene's key is `<groupkey>_<scenekey>`; over 32 characters or colliding, it is unresolved unless
      pinned (6.4).

## 12. Review log

### API review of the client-needs additions (2026-12-05: six lenses and a refuter)

Lenses: diff review, client contract, semantics and concurrency, ramps, security, evolvability. A refuter checked
every finding. Decisions O1 to O19 are in §11, question 10; O20 (CineLight's snapshot), O21 (linear ramps both
ways) and O22 (every curve both ways) followed it.

Accepted, in the sections named: identity and keys (3.1); one household per instance (3.1); tolerant reader
(3.1); conventions, units and the body limit (3.1); the new problem types (3.1); the real status in a 202, `abandoned`,
the extra command-event fields and `Prefer: wait` on the command endpoint and for supersession (3.2); the lock
discipline, `playpause` from the device, all-off across queues, the volume caps, deadlines and the shutdown
outcomes (3.3); `catalogue-changed` and the per-address cap (3.4); the Host check, the no-replayable-output rule
and Companion on loopback (3.5); the `household/home` resource (5.1); the 5.4a sequence and validation (5.4a);
favourites caching (5.5); stream URL rules and DIDL (5.6); coalesced reads and household pinning (5.7); the Hue
decimal brightness, overlap handling, scene keys and both CA roots (6); the ramp design (step 9); the hardware
checks (10); and the editing errors in the plan (restored 5.5 heading, wording fixes, the all-off path, CLAUDE.md
scope).

Changed:
- **Host allow-list (O18).** v3 removed it as proportionality advised. The review showed Origin rejection doesn't
  stop a rebinding page's `GET`s (a same-origin `GET` has no `Origin`). It returns as an IP-literal, `localhost`
  and configured-names check, which has none of the DHCP cost.
- **Proportional group volume** (the first design) became per-room `SetVolume` with each room's cap (O8), because a
  proportional change breaks per-room caps.
- **Permanent keys** became pinned-by-id keys (O9), because a name-derived key can't be permanent.
- **Only the legacy Hue CA** became both roots (6.5), because firmware may move a bridge to the newer one and there
  is no override.
- Downgraded to a note or later work: a configurable instance name, cross-service rooms, a readable mirek on groups
  (step 9), availability states beyond online and offline, a command-less service, and a ramp transition cap
  beyond the bridge's (step 9 limits).

Rejected, with why:
- **B8** (a snapshot flag for missed events): a snapshot after `Last-Event-ID` already means it; one line in
  `docs/API.md` (3.7).
- **C12** (idempotency keys): desired-state commands are idempotent; a line in `docs/API.md` says not to retry
  relative ones blindly.
- **C17**: the Hue toggle-pair behaviour on a part-lit room is accepted (O16).
- **C20** (a distinct problem for an old-epoch command id): a 404 is right; a restart shows as an `epoch` change.
- **E4** (the alert timer trusting Companion values): it reads deck-adapter's own health already.
- **E7** (an allowed-hosts list for stream URLs, a deny list for private ranges): the service never fetches a client's
  URL, and the LAN is the trust boundary.
- **E11** (Hue limiter starvation by one client): there is already at most one queued command per group at the
  limiter.
- **F17** (a generalised ramp shape with per-service specs): not needed before a second ramping device exists.

### v2 → v3 (second review: consistency, proportionality, security and operations)

Owner decisions:
- **Three services stay** (proportionality proposed one app with the same modules).
- **Deploy by script over SSH for v1**; no self-hosted runner (both proportionality and security).
- **The full v2 scope stays**: outcome buffer and command events, SSE replay, desired state with merging, and the
  CineLight and liminal endpoints. Proportionality proposed deferring them behind unchanged shapes.

Accepted:
- **Consistency:** the topology read/write lock and Hue queue keys (CLAUDE.md wording updated); `intoCommandId`,
  no-op toggles and `Prefer: wait` results; the staleness table, a 429 retry bounded from enqueue, and `desired`
  recomputed on failure; synchronous versus outcome errors; unresolved names instead of failed start-up; `snapshot`
  in the envelope, one ordered subscriber queue, and `seq` under the lock; Spring test slices, the `pact` tag, and
  PIT narrowed off web classes; a longer 1b list; CLAUDE.md fixes; config binding scope; deck variables
  (`hue_room_`, `hue-zones`, `_grouped`, `bridge/home`, resync from the cache); health probes and an always-UP
  `devices` indicator; the ArchUnit allow-list for Boot 4 and split packages; scene recall as `/recall` and the
  scene `group` format; the 10/s light class deferred until a per-light endpoint exists.
- **Proportionality:** the step 1c spike; service-qualified resource identity (in the envelope, not the paths);
  favourites browsed per play, with no cache or ContentDirectory subscription; the volume cap; `deck_last_error`;
  no TLS-off switch and no CA override; image and action pinning; no autoheal; `X-Client-Id` optional; Origin
  rejection without a Host allow-list.
- **Security and operations:** no self-hosted runner; Dependabot auto-merge narrowed; no Docker socket in any
  container (in-process watchdog); digests, provenance and attestation checks; release state outside `.env`,
  bounded health polling, rollback without `latest`, a deploy lock, optional-only config additions; ufw required,
  with deck-adapter on localhost and a fixed SSDP port; Companion's password and firewall rule; `Origin: null`
  rejected, no CORS ever, NOTIFY method and Host checks; the Hue key as a compose secret, health-only actuator
  exposure, backups without the key; a dead man's switch for alerting and container resource limits; NOTIFY size,
  concurrency and timeout limits, secure XML processing, sanitised event text; NVD as an Actions secret only;
  publish-only `packages: write`.

Changed:
- **Host allow-list (consistency 15, security 8).** Both asked to specify it more tightly; proportionality asked to
  remove it. It is removed: rejecting every `Origin` covers the browser attacks it was for, and it would break on
  a DHCP change.
- **Missing `X-Client-Id` (consistency 15)** asked for 400; it is optional and logged as `unknown` instead, so curl
  works. Since 2026-12-08 it is required on `GET /v1/events` only (3.5).
- **Dependabot and auto-deploy (security 2).** With deploys manual, a merged update no longer reaches production
  by itself; auto-merge is narrowed anyway.

Rejected: none.

Codex review of PR #3 (both accepted):
- **Supersession by family** (3.3): superseding per resource would let a set volume silently discard a queued
  group change.
- **Per-service stream freshness** (7, 9): resending the cache kept `deck_sync_ts` fresh while a service's stream
  was dead, so neither the buttons nor the alert timer would notice.
- **Buffer Hue events during the resync** (6.3): a change between the snapshot GET and the start of delta
  processing was lost, because the bridge keeps no event buffer. The stream now opens first and its events are
  buffered and replayed after the snapshot; a 5-minute reconciliation GET backs it up.
- **Per-coordinator serialisation** (3.3): the topology read lock let two rooms' multi-call transport sequences
  (a favourite's queue, URI, seek and play) interleave on a shared coordinator. Transport commands now hold a
  per-coordinator lock for their whole sequence.
- **Replay only within the buffer** (3.4): a `Last-Event-ID` older than the ring buffer, in the current epoch, would
  have got a partial replay and left the client silently stale. It now gets a fresh snapshot.
- **Changelog entry** added for this PR.
- **Supersession respects dependent commands** (3.3): with `group`, favourite, `ungroup` queued, superseding the
  `group` would have played the favourite on the wrong coordinator. A command is now superseded only when nothing
  queued between it and its replacement depends on that family's state.
- **Partial updates don't supersede** (3.3): a brightness-only light update would have discarded a queued scene
  recall. A later command now supersedes only if it covers the earlier one's whole effect.

### v1 → v2 (first review)

Accepted, as written above unless noted:

- **Sonos:** favourites refresh needed a ContentDirectory subscription; 412 on renewal means re-subscribe, not
  offline; host firewall rules for SSDP replies and NOTIFY; join targets the target group's coordinator, with
  coordinator-leave semantics; queues keyed by room, coordinator resolved at run time; `SetRelativeVolume`;
  topology rules (invisible members, satellites, households, duplicate names); favourite metadata and URI-scheme
  routing; the Connection Security settings and SSA-2025-0002; local-address selection; SID and SEQ handling;
  NOTIFY source and SID checks, XXE, token redaction; state model and radio track parsing; stream URL details; the
  NOTIFY server's executor.
- **Hue:** bridge-wide rate limiting with merging; toggle from desired state; event-stream resync and liveness;
  lazy name resolution; the TLS trust manager; hue-java-client as reference only; `activeScene` from
  `status.active`; zones; light-PUT units and ranges; transitions on on/off/all-off; `bridge_home` resolved from its
  services; no client key in the app-key step; HTTP client settings; synchronous outcomes for CineLight
  (`Prefer: wait`).
- **Architecture:** command ids and outcomes; desired vs reported state; queue bounds, timeouts, staleness by type
  and shutdown order; SSE snapshot race, resume, slow consumers, limits; one event envelope with occurrences;
  best-effort 503 and offline on failed commands; a cross-device room registry with permanent keys; problem JSON
  everywhere; kebab-case config and per-service validation; deck staleness and variable generation; client ids
  and Host/Origin checks.
- **Testing and operations:** the Pact `spring7` artifact and in-reactor pact ordering; PIT targeting, exclusions
  and its own job; enforcer convergence; WireMock replaced; Clock and scheduler seams; port-0 servers and a
  generated test CA; the JaCoCo policy; image build, publish, deploy and rollback; process-only health and
  healthchecks; log rotation; alerting; config-mount pitfalls; Dockerfile layering; Sonar on `main` failures;
  committed OpenAPI with drift and diff checks; backups.

Changed:

- **Contracts.** The review proposed dropping Pact for OpenAPI plus schema validation. The owner asked for Pact, so
  both stay with separate jobs: OpenAPI is the published contract (drift and breaking-change checks), Pact checks
  what each consumer relies on. Their overlap inside this repo is accepted.
- **PIT on every PR.** The review proposed weekly only, as CineFilm does. It stays a PR gate, as the owner asked,
  but in its own parallel job, targeted at logic packages, with a weekly full run as well.
- **Hue TLS.** The review suggested the leaf pin as a fallback for "old self-signed bridges". The pin stays as an
  option, but which CAs ship waits for the real bridge.

Rejected: none.
