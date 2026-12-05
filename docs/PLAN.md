# Plan: home-control device services

Status: **v3, revised after the second adversarial review** (2026-12-05). The decided architecture is in
`CLAUDE.md`; this file holds the detail. v1 was reviewed through four lenses (Sonos, Hue, architecture, testing and
operations): 58 findings. v2 was re-reviewed through three (consistency, proportionality, security and operations):
44 findings. "Review log" at the end records what was accepted, changed or rejected, and the owner's decisions.

## 1. Research notes

- **Companion 5.1.3** (installed on `dockermacmini`, Stream Deck **Mini**: 6 keys, 2×3). `POST /api/custom-variable/<name>/value`
  with a `text/plain` body sets a variable; an unknown variable gets 404 (`companion/lib/Service/HttpApi.ts` at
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
sonos-service/                  api/ config/ core/ + upnp/ (Spring-free client behind SonosTransport)
hue-service/                    api/ config/ core/ + client/ (Spring-free CLIP v2 client)
deck-adapter/                   events/ companion/ config/
pacts/                          committed Pact files (written by consumers, verified by providers)
companion/                      exported Companion config and the generated variable list
docs/                           PLAN.md, SETUP.md, API.md, DEVELOPMENT.md
```

`ResourceKey` moves from `platform-common` to `platform-core` (the module is renamed in step 1b).

**Three processes, kept deliberately** (owner, 2026-12-05). The proportionality review proposed one Spring Boot app
with the same modules. The owner kept three services: each client talks to the real service boundaries from the
start, and the cross-process cost (SSE resume, Pact, three health-gated containers) is accepted.

**What goes in platform modules:** only what at least two modules use, with no device-domain types and no
per-service DTOs. The modules use separate packages: `org.gregochr.home.platform.core` (platform-core) and
`org.gregochr.home.platform.web` (the starter). ArchUnit enforces an allow-list:
- platform-core: `org.gregochr.home.platform.core..`, `java..`, `org.slf4j..`, `tools.jackson..` and
  `com.fasterxml.jackson.annotation..` (Boot 4 uses Jackson 3);
- the starter: all of those, plus `org.gregochr.home.platform..`, `org.springframework..` and `jakarta.servlet..`.

Services never depend on each other; clients never share a service's DTO classes.

## 3. The shared API shape (platform modules)

Every device service exposes the same shape, so heating, a doorbell or an Apple Home bridge add resource kinds,
not new conventions.

### 3.1 Resources and versioning

- Resources are `/v1/{kind}/{key}`: `rooms/lounge`, `zones/cinema`, `scenes/movie`, later `thermostats/hall`.
  Keys are `ResourceKey`s and are **permanent**: a future HomeKit bridge derives accessory IDs from them, so a
  rename breaks pairing.
- **A resource's identity includes its service.** `rooms/lounge` exists in both Sonos and Hue, so the identity is
  `{service}:{kind}/{key}` (`hue:rooms/lounge`). Paths don't need it (each service has its own host and port), but
  the event envelope, state and anything that merges services (a HomeKit bridge, a combined dashboard) use the full
  identity. Each service's name (`sonos`, `hue`) is a `ResourceKey` set in its configuration class, not config.
- Actions are always `/{kind}/{key}/{action}`, including scene recall (`/v1/scenes/{scene}/recall`).
- `/v1/state`, `/v1/events`, `/v1/commands/{id}` and every command are versioned. `/actuator/health` (liveness and
  readiness groups) is not. A breaking change means `/v2` beside `/v1`.
- Errors are RFC 9457 problem JSON everywhere, with a `type` per error: `unknown-resource` (404),
  `device-offline` (503), `queue-full` (429), `conflict` (409, e.g. a room joining its own group, volume on a
  fixed-volume player), `invalid-request` (400), `api-disabled` (503, e.g. Sonos UPnP off), `stale` (409, a
  command dropped as stale, returned only under `Prefer: wait`), `rate-limited` (503, the bridge kept answering
  429), `forbidden-origin` (403), `not-found` (404, an unknown path or command ID), `method-not-allowed` (405),
  `not-acceptable` (406), `unsupported-media-type` (415), `shutting-down` (503), `subscriber-limit` (503, the 33rd
  `/v1/events` subscriber) and `internal` (500, never with a stack trace or exception message). The `type` URI is
  `urn:home-control:problem:<slug>`: it's stable and resolves nowhere, which RFC 9457 allows.
- Which errors are **rejected at enqueue** (synchronously, instead of a 202): 400, 404, 429 (queue full), 503 when
  the device is already known offline or the API disabled, and 409 only where the request alone shows the conflict
  (self-join). Everything the device decides (a fixed-volume player, next on radio) is a `failed` outcome with
  `conflict`, never a synchronous 409.

### 3.2 Commands and outcomes

- A command returns **202** with `{"commandId":"…","status":"queued"}` and `Location: /v1/commands/{id}`.
- Outcomes: `succeeded`, `failed` (with a problem), `dropped_stale`, `superseded` (a later command of the same
  family for the same resource replaced it before it ran; see 3.3), `merged` (folded into another, e.g. volume steps). `superseded` and `merged`
  carry `intoCommandId`. A toggle pair that cancels out records both as `succeeded` with `"noop":true`. Outcomes
  are kept in a TTL ring buffer (10 minutes, 1,000 entries), served at `GET /v1/commands/{id}`, and emitted as
  `command` events. Clients must tolerate outcome values they don't know.
- Every outcome records the caller's `X-Client-Id` (3.5) and its enqueue, start and finish times.
  `GET /v1/commands?resource=&client=&limit=` lists the buffer newest first, for the admin screens' command log
  (step 8) and for debugging; it is never a source of state.
- `Prefer: wait=N` (RFC 7240, N ≤ 10 s) waits for the **final** outcome, following `intoCommandId`: `succeeded`
  returns 200 with `Preference-Applied: wait`, `failed` returns its problem, `dropped_stale` returns 409 `stale`. If
  N passes first, it returns the normal 202 without `Preference-Applied`. CineLight and liminal use it; Companion
  buttons don't.
- 503 at enqueue is a **best-effort fast fail** when the device is already known offline. The authoritative
  failure is the outcome.

### 3.3 Queues

- One bounded queue per **resource key** (16 entries, after merging; full → 429), worked by one virtual thread, so
  commands for a resource run in order.
- **Sonos topology lock.** Each household has a `ReentrantReadWriteLock`. Group and ungroup take it in write mode;
  every other Sonos command takes it in read mode while it resolves the room's coordinator (at run time, never at
  enqueue) and makes its call. A topology command re-reads topology with a synchronous `GetZoneGroupState` while it
  holds the lock and never waits for an event, so it can't deadlock. Two rooms in one group therefore can't send
  conflicting transport commands to the coordinator mid-regroup.
- **Per-coordinator lock.** Rooms in one group share a coordinator, and several commands are multi-call sequences
  (a favourite is `AddURIToQueue`, `SetAVTransportURI`, `Seek`, `Play`). So every command that acts on the
  coordinator's transport (play, pause, `playpause`, next, previous, favourite, stream) also holds a lock keyed by
  the coordinator's UUID, resolved at run time, for its **whole** sequence. Two rooms' sequences on one coordinator
  then run one after the other, never interleaved, and the later one wins as on the Sonos app. Room-local commands
  (volume up, down and set) don't take it and stay concurrent. Lock order is always topology read lock, then
  coordinator lock, so neither can deadlock.
- **Hue** queues are keyed by the group a command acts on: a scene recall is queued on its group's resource
  (`zones/cinema`), not on `scenes/movie`; `all-off` is queued on `bridge/home`. All of them then pass one FIFO
  bridge limiter (6.2).
- **Command attributes.** Each command type declares its family (or none), the families it depends on, whether
  it reads state at run time, and whether it goes stale. Staleness and run-time reads are separate attributes:
  `playpause` reads at run time, goes stale after 5 s, has no family, and depends on `grouping`. The full contract
  (`CommandSpec`) is in `docs/STEP-2.md`.
- **Staleness and run-time reads, by command type.** Staleness is measured from enqueue to start.

  | Class | Commands | Rule |
  |---|---|---|
  | Relative | transport (play, pause, next, previous), volume up/down, favourite, stream | `dropped_stale` if not started within 5 s, so a recovered speaker doesn't replay a burst |
  | Desired state | on, off, light, scene recall, set volume, group, ungroup, all-off | never stale; `superseded` only by a later command of the **same family** for the same resource |
  | Read at run time | toggle, `playpause`, `group/toggle` | reads `desired`, else `reported`, when it starts |

- **Supersession is per family, not per resource.** A family is the part of a resource's state that commands
  replace wholesale:

  | Family | Commands | Resource |
  |---|---|---|
  | Sonos `volume` | set volume | `rooms/{room}` |
  | Sonos `grouping` | group, ungroup, `group/toggle` | `rooms/{room}` |
  | Hue `lighting` | on, off, toggle, light, scene recall | the room or zone |
  | Hue `all-off` | all-off | `bridge/home` |

  A queued command is superseded only by a later command of the same family on the same resource that **covers**
  it, **only if no command still queued between them depends on that family's state**, and **only if the later
  command doesn't itself depend on its own family**. Otherwise both run, in order. The last rule came from Codex's
  review of PR #3 and was deferred to step 2: with `group(to=default)` then `group/toggle` queued, the toggle reads
  the grouping that `group` creates, so it must never supersede it. `off` still supersedes a queued toggle, because
  `off` doesn't depend on the lighting state. A superseded command no longer counts as "between", so `group`,
  `group/toggle`, `ungroup` leaves only the `ungroup`.

  **Combining** happens only with the adjacent queued command: volume steps merge into one, which keeps the later
  ID and the earlier enqueue time; a pair whose net effect is exactly nothing (a Hue toggle pair) cancels, and both
  are recorded `succeeded` with `noop`. `group/toggle` and `playpause` pairs never cancel, because their end state
  can differ from the start. The 16-entry bound counts queued commands only, not the running one, and a 429 leaves
  no outcome or event behind. Nothing ever combines with, supersedes or interrupts the running command.

  "Covers" means the later command leaves nothing of the earlier one's effect worth keeping. Every command except
  a partial light update replaces its family's state wholesale. A partial light update, `PUT …/light` with only
  some of `on`, `brightness`, `mirek`, sets only those fields:
  - `off` and all-off cover everything in their family, since nothing else matters once the lights are off;
  - a scene recall covers on, `light` and earlier recalls;
  - `on` covers only `on` and `off`;
  - a partial `light` covers only earlier `light` commands whose fields it fully includes. It never covers a scene
    recall: brightness after a scene runs after the scene, so the scene's colours stay.
  - Sonos set volume, group and ungroup replace their family's state wholesale, so each covers its own family. These commands
  depend on a family:

  | Family | Depended on by |
  |---|---|
  | Sonos `grouping` | every coordinator command: transport, `playpause`, favourite, stream, and `group/toggle` |
  | Sonos `volume` | volume up and down (relative to the current volume) |
  | Hue `lighting` | toggle (reads the current on state) |
  | Hue `all-off` | nothing |

  So `group(to=kitchen)`, favourite, `ungroup` all run in that order, and the favourite plays on the kitchen
  coordinator. With no favourite between them, the `ungroup` would supersede the `group`. Commands of different
  families never supersede each other and keep their queue order: a queued `group` followed by a set volume both
  run, group first. The same rule limits the Hue limiter's merging (6.2): pending commands merge only across a run
  with nothing between them that depends on the group's state. Relative commands have no family and are never superseded (they can only be
  `merged`, as volume steps, or `dropped_stale`). `desired` is likewise held per family, so a pending volume never
  hides a pending group change.
- When a command fails, `desired` for its family is recomputed from that family's commands still queued (or
  cleared if none are).
- **Volume cap:** every Sonos volume command clamps to `sonos.max-volume` (default 60, optional per room). A clamped
  command still succeeds and the clamp is logged, so a bug, retry or replay can never take a bedroom to 100.
- **Timeouts** on every device call: connect 2 s, request 5 s (configurable). A timeout fails that command and marks
  the device suspect (see 3.6).
- **Execution deadline.** Each command gets a deadline (`max-run`, default 30 s). Executors use it for timed waits
  on locks and the Hue limiter, and fail the command when it passes, so a busy coordinator fails one command
  instead of wedging a queue. `max-run` is a liveness signal only: the platform never interrupts a running
  command.
- **Shutdown** (`stop_grace_period: 20s` in compose; Spring's per-phase timeout is 5 s):
  1. stop accepting commands (503 `shutting-down`);
  2. drain with an 8 s deadline;
  3. record undrained commands, including one still running at the deadline, as `dropped_stale`;
  4. complete pending `Prefer: wait` responses and close event streams (before the web server's graceful phase,
     which would otherwise wait on them);
  5. unsubscribe from devices.

### 3.4 State and events

- State is per resource: `{"reported":{…},"desired":{"<family>":…}|null,"pendingCommandId":"…"|null}`.
  `reported` comes from the device. `desired` is the optimistic intent per family, from queued and running
  commands **and from settling**. Run-time-read commands use `desired` if present, else `reported` (3.3), so two
  quick presses don't both read a stale "off". A running command reads the value frozen when it started, never one
  that changes under it.
- **Settling.** A device reports a change after the command succeeds (Hue about 1 s later, spike B6). So a
  succeeded command's result stays in `desired` until the service says the report matches it (allowing for
  rounding), or 3 s pass, or a later dependent command succeeds. `desired` can therefore be non-null while
  `pendingCommandId` is null. The cost, accepted: an outside change (from the Hue app) is hidden for up to 3 s
  after one of ours. A failed command never settles.
- **Event envelope**, defined once in `platform-core`:
  `{"type":"snapshot|state|occurrence|command","service":"hue","resource":"rooms/lounge","seq":n,"epoch":"…",
  "ts":"…","data":{…}}`.
  - `snapshot` carries every resource's state; it opens each stream and has its own `seq`.
  - `state` carries the full state of one resource (never a delta), so events can be merged and a resync is
    trivial.
  - `occurrence` is something that happened and must not be merged (a doorbell ring, later).
  - `command` carries an outcome.
  - `seq` increases per service; `epoch` changes when the service restarts. Every event of every type gets its
    `seq` and enters the ring buffer under the state-store lock, so `seq` order is delivery order. Ordering is
    guaranteed per service only; clients never need cross-service ordering.
- `GET /v1/events` (SSE):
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
    reconnect. At most 32 subscribers. `SseEmitter` with no timeout; a comment heartbeat every 15 s.
- A `state` event is emitted only when the resource's state actually changes. Sonos repeats AVTransport
  metadata every 10 s while a radio stream plays (spike C4). An update that leaves the derived state equal to the
  stored state changes nothing and emits nothing. A test feeds the same NOTIFY twice.
- Text that came from a device (track, artist, names) is stripped of control characters and Companion `$(`
  sequences and cut to length before it enters state.
- The JSON Schema for the envelope (all four types) is committed in `platform-core` and tested against.

### 3.5 Clients and the LAN

No auth in v1. The boundary is the network (below). One platform filter covers every path except
`/actuator/health` and its probes, so it's deny by default, and that's where a token check slots in later.

- **`X-Client-Id`** (e.g. `deck`, `cinelight`) is logged on every request, and `unknown` when absent. It is optional,
  so curl works for debugging.
- **No browsers.** No v1 client is a browser, so any request carrying an `Origin` header, including `Origin: null`,
  gets 403 `forbidden-origin`. That stops cross-site POSTs and DNS-rebinding POSTs (the rebinding page sends its own
  origin) with no configuration. There is no `Host` allow-list: it would have to track LAN and Tailscale addresses,
  and a DHCP change would break every client.
- **No CORS, ever.** No endpoint sends `Access-Control-Allow-*`; a test asserts a preflight gets none. Adding
  `@CrossOrigin` "for a dashboard" is a design change, not a fix (recorded in `AGENTS.md`).
- **The NOTIFY listener** is outside this filter: it checks `Host` against the advertise address and accepts only
  the `NOTIFY` method (405 otherwise, including `OPTIONS`).
- **Network boundary** (`docs/SETUP.md`): `ufw` is required, default deny incoming. With `network_mode: host`
  Docker publishes no ports, so ufw rules apply.
  - 8781 and 8782 from the LAN subnet and `tailscale0`;
  - 3400/tcp from the speaker subnet only;
  - 8783 (deck-adapter, health only) is bound to `127.0.0.1` with `server.address`;
  - SSDP: the M-SEARCH socket binds a fixed source port (`sonos.ssdp-port`, default 1905) and only UDP from the LAN
    to that port is allowed (conntrack doesn't match unicast replies to a multicast query);
  - Companion's 8000 only from `tailscale0` and localhost; deck-adapter reaches it on `localhost`;
  - Tailscale ACLs limit who on the tailnet can reach 8781 and 8782.
- **Companion** has no auth by default and can press any button. Its admin password is set, but it guards only the
  web UI, never the HTTP API (spike D2). So the ufw rule above is the only thing keeping it off the LAN.
- **ufw is installed but inactive** on `dockermacmini` (spike A1). Enabling it is a planned owner change, made
  before step 3's first deploy: SSH and the existing services' rules first, then default deny.

### 3.6 Health

- Liveness and readiness cover **the process only** (queues running, event loops alive). An unplugged speaker or an
  offline bridge never makes a container unhealthy: restarting can't fix it, and it would break health-gated deploys.
- Device reachability is an informational `devices` health component that **always reports UP**, with the detail
  in its body, and is part of state (`online`, plus `api-disabled` for Sonos). So root `/actuator/health` never goes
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

## 4. Configuration

One `config.yaml` (kebab-case, Spring's canonical form), mounted read-only into every container. Each service
binds and validates `home` and its own section, and validates every map key through `ResourceKey`. deck-adapter
can't check `deck.variables` against the other sections; an unknown key there simply never receives events, and
`--print-variables` shows it.

> **Superseded in part by the answer to Q3 (§11):** the services discover every room, zone, scene and favourite
> from the devices. The `rooms`, `zones`, `scenes` and `favourites` maps below become optional overrides that pin
> or rename keys. Step 3 (Hue) and step 4 (Sonos) rewrite this section when they're planned.

```yaml
home:
  rooms:                       # the cross-device registry: key -> display name
    lounge: "Lounge"
    kitchen: "Kitchen"

sonos:
  server-port: 8781
  event-port: 3400
  ssdp-port: 1905              # fixed M-SEARCH source port, so the firewall can allow the replies
  advertise-ip: ""             # blank: the source address used to reach a speaker (see 5.2)
  seed-ips: []                 # optional: speakers to ask for the topology if SSDP finds nothing
  household: ""                # blank: the only household found (see 5.3 if there are two)
  volume-step: 3
  max-volume: 60               # every volume command clamps to this
  max-volume-per-room: {}      # optional: room key -> cap
  default-coordinator: lounge
  rooms:                       # room key (from home.rooms) -> Sonos room name
    lounge: "Living Room"
    kitchen: "Kitchen"
  favourites:                  # alias -> exact Sonos favourite name
    radio6: "BBC Radio 6 Music"

hue:
  server-port: 8782
  bridge-ip: 192.168.1.10
  bridge-id: "001788fffeXXXXXX"
  # app-key comes from the compose secret /run/secrets/hue.app-key, never from this file or the environment
  tls:
    pin-sha256: ""             # optional leaf-certificate pin, for a bridge no bundled CA covers
  rooms:                       # room key (from home.rooms) -> Hue room name
    lounge: "Living room"
  zones:                       # zone key (Hue-only areas) -> Hue zone name
    cinema: "Cinema"
  scenes:                      # scene key -> its group (rooms/<key> or zones/<key>, configured above) and Hue name
    movie: {group: zones/cinema, name: "Relax"}

deck:
  server-port: 8783            # bound to 127.0.0.1
  companion-url: http://localhost:8000
  sonos-url: http://localhost:8781
  hue-url: http://localhost:8782
  resync-seconds: 60
  variables:                   # which resources this deck shows (a Mini has 6 keys)
    sonos-rooms: [lounge]
    hue-rooms: [lounge]
    hue-zones: []
    hue-scenes: [movie]
```

- Each module's `application.yaml` maps `server.port: ${sonos.server-port}` (and so on).
- Only references inside the file stop start-up (an unknown room key, a scene whose group isn't configured).
  Names that must match a device (a Hue room, a Sonos favourite) are resolved lazily and retried; an unresolved
  name gives 404 on use and shows in health, and the service still starts with the device offline.
- **The Hue app key** is a compose `secrets:` file (`/opt/home-control/secrets/hue.app-key`, mode 0400, owned by
  uid 10001), given only to hue-service and read through `spring.config.import=configtree:/run/secrets/`. It is
  never an environment variable, so `docker inspect` and `/proc/<pid>/environ` don't show it. A log-capture test
  asserts it never appears, even at DEBUG.
- A release may only add **optional** config keys, so the previous image can still start on the new `config.yaml`
  if a deploy rolls back.
- Docker would create a *directory* for a missing `config.yaml`, so compose uses a long-syntax bind with
  `create_host_path: false` and the apps import it with a non-optional `file:`.

## 5. sonos-service

### 5.1 Endpoints (room keys from `home.rooms`)

| Method and path | Action |
|---|---|
| `POST /v1/rooms/{room}/play`, `/pause`, `/playpause` | Transport on the room's coordinator; `playpause` reads desired-else-reported at run time |
| `POST /v1/rooms/{room}/next`, `/previous` | On radio and streams the outcome fails with `conflict` (Sonos returns UPnP 701/711) |
| `POST /v1/rooms/{room}/volume/up`, `/volume/down` | That room's own volume (its visible player, never a bonded sub or surround), via `SetRelativeVolume`, capped at `max-volume` |
| `PUT /v1/rooms/{room}/volume` `{"value":0-100}` | Set that room's volume, capped at `max-volume`; a fixed-volume player fails with `conflict` |
| `POST /v1/rooms/{room}/group` `{"to":"<room>"}` | Join the *coordinator* of `to`'s group; `to` defaults to `default-coordinator`; synchronous 409 for self-join |
| `POST /v1/rooms/{room}/ungroup` | Leave the group (see 5.4) |
| `POST /v1/rooms/{room}/group/toggle` | Join the default coordinator's group, or leave if already in it |
| `POST /v1/rooms/{room}/favourites/{alias}` `{"members"?,"volume"?}` | Play a favourite (see 5.5); `members` and `volume` as for `stream` |
| `POST /v1/rooms/{room}/stream` `{"url":"…","title":"…","members"?,"volume"?}` | Play an http(s) stream URL (for liminal; see 5.6); 400 otherwise. `members` and `volume`: see 5.4a |
| `PUT /v1/rooms/{room}/group-volume` `{"value":0-100}` | Set the volume of the room's whole group (`GroupRenderingControl`), capped at `max-volume`; members scale proportionally, as in the Sonos app |
| `GET /v1/rooms/{room}` | One room's state |
| `GET /v1/catalogue` | Every discovered room (key, name, model, coordinator) and favourite (key, name, type such as radio, playlist, Apple Music station or artist Essentials, and whether it is playable); for liminal's settings, the admin screens and the deck |

Not in v1, noted for later: mute, seek. Group volume moved into v1 for liminal (2026-12-05, 5.4a).

Room `reported` state: `online`, `apiDisabled`, `coordinator` (room key), `members`, `playback`
(`PLAYING`/`PAUSED`/`STOPPED`/`TRANSITIONING`/`NO_MEDIA`, mapped from Sonos's `PAUSED_PLAYBACK` and
`NO_MEDIA_PRESENT`), `volume`, `groupVolume` (on the coordinator), `muted`, `track` (`title`, `artist`, `album`; for radio, parsed from
`r:streamContent`), `source` (`queue`, `radio`, `stream`, `tv`, `linein`, `airplay`, `favourite:<alias>` when known).
A member's playback and track come from its coordinator.

### 5.2 Discovery and addressing

- SSDP M-SEARCH for `urn:schemas-upnp-org:device:ZonePlayer:1`, MX 2, sent three times, from a `MulticastSocket`
  bound to the chosen interface and to the fixed `ssdp-port`.
- **The local address** is the source address of a UDP `connect()` to a known speaker (or the SSDP group). Loopback,
  Docker bridges (172.16.0.0/12) and Tailscale (100.64.0.0/10) are refused unless `advertise-ip` names one. The
  choice is logged at start-up and unit-tested.
- Any one reachable speaker is enough: discovery (or a `seed-ips` entry) is followed by `GetZoneGroupState`,
  which lists every player and its address. This repeats on every topology event, so DHCP address changes are
  picked up.
- The host firewall rules are in 3.5. Health reports "SSDP found 0 players".

### 5.3 Topology

- Rooms are visible `ZoneGroupMember`s. Members with `Invisible="1"` (stereo-pair secondaries, subs, surrounds)
  and `<Satellite>` children are not rooms. Internally a room is keyed by player UUID.
- Players are filtered by household (`household`, or the only one found). A configured room name that matches more
  than one visible player, or several households found with `household` blank, leaves the affected rooms
  unresolved (logged, shown in health, 404 on use); the service still starts (4: only references inside the file
  stop start-up).
- A ZoneGroupTopology event is a trigger to call `GetZoneGroupState`, not a payload to trust: newer firmware is
  reported to send reduced state in events. ZoneGroupTopology is subscribed on one player only.

### 5.4 Grouping

- Join: `SetAVTransportURI x-rincon:<coordinator UUID of the target group>` sent to the joining player.
- Leave: `BecomeCoordinatorOfStandaloneGroup` sent to the leaving player. If it was the coordinator, Sonos hands
  playback to another member: the old group keeps playing and the leaver goes quiet. Documented in `docs/API.md`.
- After every group change, topology is re-read rather than predicted.

### 5.4a Playing on a set of rooms (for liminal)

liminal plays one stream on several bedrooms' speakers as one group, and must set the volume **before** audio
starts (today it plays briefly at the previous volume, then drops). So `stream` and `favourites` take two optional
fields, and the whole sequence is **one command**, queued on the room (the coordinator) and run under the household
topology write lock (3.3):

- `members` (room keys): the group becomes exactly this room plus `members`. Rooms not listed leave it, and listed
  rooms leave their old groups. `[]` means "this room alone". Absent means "keep the current grouping", so the
  stream plays into whatever group the room is already in (documented in `docs/API.md`; liminal always sends it).
- `volume` (0–100, capped at `max-volume`): applied with `SetGroupVolume` after the topology change and before
  `SetAVTransportURI` and `Play`.
- Order: leave or join (5.4), re-read topology, set volume, set URI, play. A failure at any step fails the command
  with the step named; nothing is rolled back, and the outcome's problem says how far it got. A self-join or an
  unknown member is rejected at enqueue.
- The outcome and the room's reported state carry the resulting `coordinator` and `members`, so the client needs
  no extra read.


- Each favourite play browses `ContentDirectory FV:2` on the coordinator and matches by name. Commands are
  asynchronous, so the extra 100–300 ms is invisible, and there is no cache or ContentDirectory subscription to
  keep fresh. An alias whose name isn't found fails with `unknown-resource`. (The alias itself is checked against
  config at enqueue.)
- Each favourite's `r:resMD` is passed through as `CurrentURIMetaData`, unescaped exactly once; Spotify, Apple
  Music and TuneIn favourites fail without it (UPnP 714/800).
- Routing by URI scheme, always on the coordinator:
  - direct `SetAVTransportURI`: `x-sonosapi-stream:`, `x-sonosapi-radio:`, `x-sonosapi-hls:`,
    `x-rincon-mp3radio:`, `aac:`, `hls-radio:`;
  - through the queue: `x-rincon-cpcontainer:`, `x-rincon-playlist:`, Sonos playlists
    (`file:///jffs/settings/savedqueues.rsq#N`), single tracks. `AddURIToQueue` with `EnqueueAsNext`, then
    `SetAVTransportURI x-rincon-queue:<coordinator UUID>#0`, `Seek TRACK_NR` to the added track, `Play`. The user's
    queue is not wiped.
- **Favourites with no URI.** In the spike (C3), 3 of 5 favourites had no `res` element at all, only `r:resMD`. They
  have no scheme to route by. Step 4 captures one such favourite's `r:resMD` privately, works out how to play it
  (build the URI from its item ID and service descriptor, or play its container through the queue), and adds a
  saved, scrubbed fixture. Until that works, playing one fails with a problem that names the alias and says it has
  no playable URI. It never sends an empty URI.
- Faults 402/701/714/800 fail the command with the room and alias; a favourite whose music service is no longer
  signed in fails every time, which the problem says.

### 5.6 Stream URLs (for liminal)

`SetAVTransportURI` on the coordinator with DIDL-Lite metadata (`object.item.audioItem.audioBroadcast`, a `res`
with `protocolInfo`). Live MP3 streams use the `x-rincon-mp3radio://` prefix so Sonos treats them as radio. HTTPS
needs a certificate the speakers trust. Formats: MP3, AAC, FLAC, WAV, ALAC, Ogg Vorbis.

### 5.7 Events (GENA)

- AVTransport and RenderingControl on every visible player (coordinators change); ZoneGroupTopology on one.
- SUBSCRIBE sends `CALLBACK: <http://ip:3400/…>`, `NT: upnp:event` and `TIMEOUT: Second-1800`; renewal sends `SID`
  and `TIMEOUT` only. Renewal is scheduled at 80% of the timeout **the speaker returned**.
- **Exactly one subscription per (speaker, service).** A speaker keeps one subscription per service for each
  callback address: a second SUBSCRIBE silently replaces the first, whose SID then gets 412 (spike C4). So the
  subscription manager holds one SID per (player, service). It never subscribes again while that SID is live, and
  it re-subscribes only after a 412, an expiry, or a re-subscribe trigger below. A test asserts no duplicate
  SUBSCRIBE when topology events arrive in a burst.
- A renewal answered **412** (the speaker rebooted and forgot the SID, or another SUBSCRIBE from this address
  replaced it) gets a fresh SUBSCRIBE; only a connection
  timeout or refusal marks the speaker offline. Topology showing a changed address or `BootSeq` also re-subscribes.
- `SEQ` is tracked per SID: a lower SEQ is dropped; a gap or a new SID triggers a full read
  (`GetTransportInfo`, `GetPositionInfo`, `GetVolume`). The initial event after SUBSCRIBE is the starting state.
- On graceful shutdown, UNSUBSCRIBE every SID (best effort, 2 s).
- A periodic liveness probe (`GetTransportInfo` on each coordinator every 60 s) catches a speaker that vanished
  between renewals.
- A 401/403 from a speaker means the API is disabled or needs authentication: the room shows `apiDisabled` and
  health says to check the Sonos app's Connection Security settings.

### 5.8 The NOTIFY listener

- JDK `HttpServer` on `event-port`, with a virtual-thread executor behind a semaphore: at most 32 requests at
  once, a 5 s read timeout, and bodies capped at 256 KB (413 beyond that). It answers 200 at once and processes the
  event asynchronously.
- It accepts only the `NOTIFY` method (405 otherwise), only with `Host` equal to the advertise address, only from
  known player addresses and only for SIDs this process holds; unknown SIDs get 412, so a speaker drops
  subscriptions left over from before a restart. SIDs are guessable and source addresses can be spoofed on the LAN,
  so NOTIFY content is a display hint only: it updates state and never drives a command.
- XML from speakers is untrusted: every parser disables DOCTYPEs, external entities and XInclude and sets
  `FEATURE_SECURE_PROCESSING`. `LastChange` is parsed as a second document after unescaping, and
  `CurrentTrackMetaData` (DIDL, escaped again) as a third. Text that reaches state is sanitised (3.4).
- Raw NOTIFY and SOAP bodies and full URIs are never logged (they can carry music-service tokens); query strings
  are redacted.
- Its own health indicator and shutdown hook, since it lives outside Spring MVC.

### 5.9 The client seam

`upnp/` implements a `SonosTransport` interface (discover, topology, transport, volume, favourites, subscribe). If
Sonos retires UPnP for the port-1443 API, a second implementation replaces it without touching `core/` or `api/`.

## 6. hue-service

### 6.1 Endpoints

| Method and path | Action |
|---|---|
| `POST /v1/rooms/{room}/on`, `/off`, `/toggle`; the same under `/v1/zones/{zone}/…` | Optional body `{"transitionMs"}` |
| `PUT /v1/rooms/{room}/light`, `/v1/zones/{zone}/light` `{"on","brightness","mirek","transitionMs"}` | Any of these together, in one bridge call |
| `POST /v1/scenes/{scene}/recall` `{"transitionMs","brightness","mode":"active|static"}` | Recall, queued on the scene's group; body optional; `static` stops a dynamic scene animating |
| `POST /v1/all-off` `{"transitionMs"}` | Everything off via the `bridge_home` group, queued on `bridge/home` |
| `GET /v1/catalogue` | Every discovered room and zone (key, name), scene (key, name, its room or zone, and its intended level: the mean of its actions' brightness, an "off" action counting as 0) and light (key, name, room, capabilities); for CineLight's Lighting screen, liminal's settings and the admin screens. Served from the service's cache, so a client's read never causes bridge traffic |

- `brightness` is a percentage, 0 < b ≤ 100 (the bridge treats 0 as minimum, not off). CineLight converts from its
  1–254 scale.
- `mirek` is 153–500. Lights without colour temperature ignore it.
- Setting brightness or mirek on a room that is off turns it on.
- `transitionMs` is 0 up to the bridge's own `dynamics.duration` maximum, which step 3 confirms on hardware
  and records here; there is no lower cap of ours. liminal's sleep fade gives a step a transition of up to about
  10 minutes (owner decision 2026-12-05: the curve's shape must survive exactly; see step 9).

Group `reported` state: `online`, `on` (true if any light is on), `brightness`, `activeScene` (the configured scene
in that group whose `status.active` isn't `inactive`, else null). Colour temperature isn't reported, because the
bridge returns none for groups. Bridge state (resource `bridge/home`): `online`, `unresolved` (configured names not
found).

### 6.2 Bridge calls

- **One FIFO limiter for the whole bridge**, behind the per-resource queues. Every v1 command addresses a group
  (`grouped_light` or a scene), so v1 has one class: at most 1/s. The spike saw no 429 up to 2/s, but the bridge
  merges events to about one per second per group, and 1/s keeps headroom for CineLight on the same bridge. The
  10/s per-light class comes with the first per-light endpoint. **The limiter is a plain FIFO and merges
  nothing.** Each group's queue hands the executor one command at a time, so the limiter never holds two commands
  for one group. All merging is the queue's combining and supersession on the group's queue (3.3): toggles cancel
  in pairs, and `on`, brightness, mirek and transition are combined into one `light` command before it runs. A
  scene recall is a different bridge call and is never combined into a `grouped_light` PUT, so a light update
  queued after a recall runs after it. A command waiting at the limiter is already running and can't be merged;
  at 1/s, that wait is short.
- A 429 is retried with backoff until 5 s have passed since enqueue, then fails with `rate-limited`.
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
- Reported state is the latest event's value, never a count of events: the bridge merges events to about one per
  second per group (spike B6), so a command needn't get an event of its own. A command's outcome comes from the
  PUT's response, not from waiting for an event.
- grouped_light events map to rooms and zones through `owner.rtype`. Add and delete events, and name changes on
  rooms, zones and scenes, rebuild the name→ID maps. `error` events are logged.

### 6.4 Names

Rooms and zones resolve by name; scenes by (group, name). Two scenes with the same name in one group is an
unresolved name (logged, 404 on use), not a guess.

### 6.5 TLS

- Connect to `bridge-ip`. A custom `X509ExtendedTrustManager` checks the chain against the bundled legacy
  "root-bridge" CA without hostname verification, then checks the leaf CN equals `bridge-id`, ignoring case. The
  bridge sends only the leaf, so the CA must verify the leaf directly. The leaf has no SAN, so CN is the only
  identity (spike B2). It doesn't use the JDK-wide
  hostname-verification switch.
- `tls.pin-sha256` pins the leaf for a bridge no bundled CA covers. There is no way to turn verification off and
  no CA-bundle override: an unverified connection would hand the app key to anyone on the LAN who can intercept
  traffic.
- A failure logs the leaf certificate's subject, issuer and SHA-256, so it can be pinned; `docs/SETUP.md` gives the
  `openssl s_client` command for diagnosis.
- **Only the legacy "root-bridge" CA ships**, decided from the chain the spike recorded. The newer Hue root is
  added only when a bridge that uses it (newer firmware, a Bridge Pro) appears. Step 3 commits the CA PEM with its
  SHA-256 fingerprint in this section and a test that a leaf issued by it verifies. The spike didn't run
  `openssl verify` against the CA file itself.

## 7. deck-adapter (port 8783, localhost only)

- Follows `/v1/events` on both services with `X-Client-Id: deck`, resumes with `Last-Event-ID`, and reconnects
  with backoff.
- Pushes only changed variables. Every `resync-seconds` it pushes everything again **from its cache**; after a
  reconnect, the snapshot (or the replay) refreshes the cache first.
- On a failed command outcome it pushes `deck_last_error` (room and command, short), cleared after 10 s: the one
  failure signal a deck user sees.
- A 404 from Companion is logged once per variable ("create it in Companion"). Companion down is logged once until
  it returns.
- **Freshness is tracked per service, not per push.** Resending the cache proves only that the adapter is alive, not
  that its view is current, so the adapter keeps two kinds of timestamp (Unix seconds):
  - `sonos_sync_ts` and `hue_sync_ts` advance only while that service's stream is **fresh**: connected, its
    snapshot or replay fully applied since the last (re)connect, and an event or heartbeat received within the last
    30 s (the services send a heartbeat every 15 s, 3.4). While a stream is disconnected or still catching up, its
    timestamp stops advancing, even though the cache resync keeps running.
  - `deck_sync_ts` is the adapter's own heartbeat, pushed on every resync whatever the streams' state.
- A service's buttons use an expression feedback that greys out when that service's `*_sync_ts` is over 90 s old
  (`$(internal:time_unix) - $(custom:hue_sync_ts) > 90` with the internal "Variable: Check boolean expression"
  feedback, shown working in spike D3). If `deck_sync_ts` is stale too, the adapter
  itself is down. On graceful shutdown, the adapter pushes `*_online=0`.
- `--print-variables` prints the exact variable list for the configured `deck.variables`. The list is committed to
  `companion/` with the exported config.
- Variables (keys from config):

| Variable | Value |
|---|---|
| `sonos_<room>_playing`, `_online` | `1` / `0` |
| `sonos_<room>_grouped` | `1` when the room is in a group with more than one room |
| `sonos_<room>_track` | `Artist – Title`, cut to 40 characters (already sanitised by the service) |
| `sonos_<room>_volume` | `0`–`100` |
| `hue_room_<room>_on`, `hue_zone_<zone>_on` | `1` / `0` |
| `hue_scene_<scene>_active` | `1` / `0` |
| `hue_online` | `1` / `0`, from `bridge/home` |
| `sonos_sync_ts`, `hue_sync_ts` | Unix seconds, advanced only while that service's stream is fresh |
| `deck_sync_ts`, `deck_last_error` | Unix seconds (adapter heartbeat); short text or empty |

- Companion layout for the Mini: a home page (Sonos play/pause, Hue room toggle, movie scene, all-off, page keys)
  and one page per service. Designed in step 6 with the owner.
- Companion buttons call the services directly, so they keep working while the adapter is down; only feedback goes
  stale, and `deck_sync_ts` shows that.
- deck-adapter health reports each stream's freshness (connected, caught up, last event age) alongside Companion
  status (3.6).

## 8. Testing

- **Unit tests** for everything in `core/`, `upnp/`, `client/`, `events/`, `companion/` and the platform modules,
  with fakes for device clients.
- **Time:** every class that waits, schedules or measures age takes a `java.time.Clock` and a scheduler; tests
  advance a manual clock. `Thread.sleep` is banned in `src/test` (ArchUnit). Awaitility only for hand-offs between
  threads. The fakes (`ManualScheduler` with its clock, a recording subscriber, a command-spec builder) ship in
  `platform-core`'s test-fixtures jar (package `…platform.core.testing` only), and services depend on it in test
  scope. The Dockerfile therefore builds with `-DskipTests`, not `-Dmaven.test.skip=true`, so that jar exists.
- **Sonos XML fixtures:** topology (a stereo pair, a sub, surrounds, two households), `LastChange` events,
  favourites (radio, Spotify, playlist, container), SOAP faults, and an XXE payload that must be rejected.
- **Fake devices, no WireMock:** WireMock 4 is still a beta and its Jetty clashes with Boot's. Instead:
  - Spring's `MockRestServiceServer` for `RestClient` calls (Companion);
  - okhttp `mockwebserver3` (with `okhttp-tls` for a test CA generated at test time, never a committed key) for the
    Hue bridge, including a held-open event stream that pushes on demand;
  - the JDK `HttpServer` as a fake speaker accepting SOAP, SUBSCRIBE, UNSUBSCRIBE and sending NOTIFY.
  Every server, including the NOTIFY listener under test, binds port 0.
- **SSDP** is behind an interface; the parser is tested from fixtures, and the one real-socket test is tagged.
- **Contracts:**
  - **OpenAPI is the published contract.** Each service's generated `openapi.json` is committed, a test fails when
    the running service drifts from it, and CI runs `openapi-diff` against `main` and fails on a breaking `/v1`
    change.
  - **Pact** (owner's choice) checks what each consumer actually relies on. Consumer tests in deck-adapter write to
    the committed `pacts/` folder (`pact.rootDir=${maven.multiModuleProjectDirectory}/pacts`); providers read it
    with `@PactFolder`, and a missing pact fails. CI fails if
    `pacts/` changed during the build (a stale pact). The provider artifact is `au.com.dius.pact.provider:spring7`.
    REST interactions verify through `MockMvcTestTarget`, event payloads (V4 message interactions) through
    `MessageTestTarget`, chosen per interaction. Pact checks payloads, not stream behaviour, so ordering, snapshot,
    resume and slow-consumer handling have their own tests. A Pact Broker comes when consumers in other repos do.
- **Spring tests:** one `@SpringBootTest` per service (context loads with fakes), plus `@WebMvcTest` slices for the
  command endpoints, the OpenAPI drift test and the Pact provider tests. All are tagged `spring`; Pact tests are also
  tagged `pact`. The starter's filters, controllers and SSE endpoint are covered here (JaCoCo counts them), not by
  PIT.
- **Security tests:** a preflight gets no CORS headers; any `Origin` gets 403; the NOTIFY listener rejects other
  methods, a wrong `Host`, oversized bodies and an XXE payload; the Hue app key never appears in captured logs.
- **Real devices:** `@Tag("real-device")` smoke tests, run by hand on `dockermacmini`, never in CI.
- **Coverage:** every class 95% lines and 90% branches. Only `*Application` classes are excluded, with the reason in
  the pom. Prefer sealed types and exhaustive switches to unreachable `default` branches.
- **Mutation testing:** PIT targets `core`, `upnp`, `client`, `events`, `companion`, `platform-core` and the
  starter's non-web classes, excludes `*Application`, `config`, `api` and `org.gregochr.home.platform.web` packages, and excludes tests tagged `spring`, `pact` and `real-device`
  and ArchUnit tests (a drift test, as in goldenhour, keeps those lists honest). `STRONGER` mutators, 85% mutation
  score, no separate coverage threshold (JaCoCo owns that), 4 threads. It runs in its own parallel CI job on every
  PR (`-Ppit`), and a weekly full run opens an issue on failure.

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
  dependency:resolve-plugins` with `-DexcludeGroupIds=org.gregochr.home`. Then `-Dmaven.test.skip=true`, a fixed
  `finalName`, Spring Boot's layered `jarmode=tools extract`, `-XX:+ExitOnOutOfMemoryError`, `USER 10001`, and a
  `HEALTHCHECK` on `/actuator/health/liveness` with `--start-period=60s --interval=10s --retries=3` (a small Java
  probe if the JRE image has no `curl`).
- **Compose hardening:** per service `mem_limit: 384m`, `pids_limit: 256`, `cpus: 1`, `read_only: true` with a
  tmpfs `/tmp`, `cap_drop: [ALL]`, `security_opt: [no-new-privileges:true]`, and `stop_grace_period: 20s`. The
  JVM's `MaxRAMPercentage` then applies to the container limit, not to host RAM shared with goldenhour and Postgres.
  `depends_on` for deck-adapter uses `condition: service_healthy`. Image references are `${SONOS_IMAGE:?}` style
  digests, with no `latest` fallback.
- **Deploy** (owner, 2026-12-05): **no self-hosted runner is registered to this repo.** It is public, and a fork PR
  can bring its own workflow targeting any runner the repo has, which here would mean Docker (root) on a box shared
  with production services. v1 deploys with `scripts/deploy.sh vX.Y.Z`, run by the owner over Tailscale SSH:
  - it looks up the tag's image digests, runs `gh attestation verify oci://…@sha256:… --repo
    gregochr/home-control` for each, and writes the digests (never tags) into a compose override;
  - it keeps release state in `/opt/home-control/release.json` (current and previous digests), never in `.env`;
  - it records each container's RestartCount, runs `docker compose up -d`, then polls for up to 180 s and fails on
    `unhealthy`, `exited`, `restarting` or a higher RestartCount;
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
  host systemd timer runs every 5 minutes and checks three things:
  - each service's liveness;
  - that each RestartCount rose by fewer than 3 in the last hour;
  - that `deck_sync_ts`, `sonos_sync_ts` and `hue_sync_ts` are each under 5 minutes old, read back from
    Companion's variables, so a dead stream alerts even while the adapter keeps resending its cache.

  Only if all pass does it ping a [healthchecks.io](https://healthchecks.io) check (one check, 5-minute period,
  10-minute grace; its ping URL is a secret file on the host, like the Hue key), which alerts the owner privately
  when the pings stop. No health detail goes into public issues. `ci.yml` failures on `main` still open an issue
  through `ci-failure-issue.yml`, since those hold no house data.
- **Logs:** JSON, with `room`, `command`, `device` and `client` fields; Docker's `local` log driver with rotation
  (10 MB × 5).
- **Backups:** Companion's config is exported to `companion/` after each change. A nightly copy of Companion's
  config directory and the host's `config.yaml` (location agreed in step 7) **excludes** `secrets/`. Re-creating
  the Hue key takes a minute with the link button; `docs/SETUP.md` explains that and how to revoke the old key. If
  the owner wants the key backed up, it is encrypted with `age` to a key that isn't stored on the box.

## 10. Build order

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
     `tls.pin-sha256` only, `zones`, `scenes.*.group`); `.env.example` removed or reduced to image digests;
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
2. The platform modules, planned in `docs/STEP-2.md`, as three PRs:
   - **2a:** `platform-core` foundations: identity, problems, seams, liveness and the watchdog, the state store,
     the event log, the codec and schema, and the test-fixtures jar.
   - **2b:** `platform-core` commands: specs, the planner, queues and settling, outcomes, `Prefer: wait` parsing.
   - **2c:** the starter: problem JSON, the filters, the `/v1` endpoints and SSE, health, lifecycle, defaults.
3. hue-service, with the OpenAPI drift test, `openapi-diff` in CI and the starter's springdoc metadata (moved from
   step 2: they need a service's `openapi.json`). Then `docs/SETUP.md` (app key as a secret, ufw, Companion password, compose) and the first real
   deploy with `scripts/deploy.sh`.
4. sonos-service: transport seam and parsing first, then events, then queues and endpoints.
5. deck-adapter, with the first pacts, provider verification and the `pacts/` stale check (moved from step 2: until
   a consumer writes a pact there is nothing to verify, and "a missing pact fails" would break step 3).
6. `companion/` layout and variables for the Mini, `docs/API.md`.
7. Alerting timer and heartbeat, backups; real-device smoke tests on `dockermacmini` (needs you).

**After v1** (out of v1 scope, planned now so v1 doesn't block them):

8. **Admin screens**, a separate client app, never part of a service. Mockups of four screens exist (devices,
   discovery and keys, commands and health, favourites and scenes). It needs its own auth and origin, because the
   services reject browser origins (3.5), and it uses `GET /v1/catalogue` and `GET /v1/commands`. Editing key
   overrides from the UI would need a config write API; until then it shows YAML to copy.
9. **Curved ramps, then liminal and CineLight move onto the services.** See 11, question 9.
   - **Ramps belong to the services** (owner, 2026-12-05). A fade is one resource's desired state over time, so
     every client gets the same curve, and only the service can settle a ramp against other commands.
   - `POST …/ramp` on a Hue room or zone and on a Sonos room or group:
     `{"to","durationMs","curve":"linear|logarithmic|cubic","mirekTo"?,"thenOff"?}`. The curve is kept exactly:
     the runner sends points on the curve as ordinary short commands through the normal queue, each Hue point
     with a transition equal to the gap to the next, so the bridge interpolates between them (liminal's method
     today, without its ~253 scheduled jobs).
   - Any other command for the same family cancels the ramp, recorded as `superseded`. `DELETE` on the ramp's
     command cancels it too. Progress is emitted as events, for liminal's progress display.
   - A ramp outlives the 30 s `max-run` (3.3), so it has its own runner beside the queue. What a service restart
     does to a running ramp (resume or drop, and say so) is decided when this step is planned.
   - liminal fixes to make as it moves (found 2026-12-05): its sleep fade cancels the final "off" step, so the
     lights stay at about 1% (owner: a bug, they should turn off); one speaker plays into its existing group
     (fixed by `members`, 5.4a); pausing in the Sonos app during a sleep ramp is undone as if it were a drop.

Each step is planned here, implemented by Sonnet, and lands as its own PR with every gate green.

## 11. Open questions

1. ~~Is `dockermacmini` the target?~~ Yes: Ubuntu 24.04, x86_64, Companion installed, the Mini connected.
   It's on the same LAN as the speakers and the bridge (owner, 2026-12-05); the spike confirms multicast reaches it.
2. ~~Original square Hue bridge or Bridge Pro?~~ The square bridge, v2 (BSB002) (owner, 2026-12-05). The spike
   found its leaf issued by the legacy "root-bridge" CA, which is the only CA that ships (plus `pin-sha256` as the
   fallback).
3. ~~Which Sonos rooms, Hue rooms, zones, scenes and favourites?~~ **All of them** (owner, 2026-12-05). The
   services expose the superset of what the devices have, and each client decides what it uses:
   - the deck (in the study/office) uses the Hue `Desk` zone and the Office Sonos room;
   - CineLight uses the front room's lights;
   - liminal uses the bedroom ones.

   **Favourites:** any Sonos favourite must be playable, and the owner adds more over time. That includes Apple
   Music stations and artist "Essentials" playlists. These are container or shortcut favourites without a plain URI
   (spike C3), so step 4 must play them, not just the radio streams.

   **What this changes, for the step 3 and step 4 plans:**
   - **Discovery, not configuration.** Rooms, zones, scenes and favourites are discovered from the devices. Their
     keys are derived from device names (lowercase, non-alphanumerics to `_`, for example `guest_room`), with
     optional config overrides that pin a key or rename one. §4's maps become those overrides.
   - **Renames.** A key derived from a name changes if the room is renamed in the Sonos or Hue app, which breaks the
     permanence §3.1 asks for. So the service logs the change, and a pinned override keeps a key stable. A future
     HomeKit bridge should pin its keys.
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
     brightness or colour temperature, captures and restores nothing, and doesn't use Sonos. It also reads scenes
     (with their room or zone and intended level), rooms, zones and the bridge's status. Covered by scene recall
     with `transitionMs`, `Prefer: wait` for its success or failure, and `GET /v1/catalogue`. Its current client
     has no timeout, so a hung bridge blocks the Plex webhook; the services fix that.
   - **liminal** uses the Sonos cloud API today: it plays a stream on several speakers as one group, sets and
     reads group volume, pauses, reads "is it playing?" in three states (playing, not playing, couldn't ask) and
     restarts on a drop. On Hue it sets rooms' brightness and colour temperature with transitions. It ramps both
     itself, with curves whose shape matters (owner).
     - Covered in v1: `members` and `volume` on play (5.4a), group volume, outcomes with `Prefer: wait`, `online`
       and 503 for "couldn't ask", events with the 15 s heartbeat, and long Hue transitions (6.1).
     - After v1: curved ramps in the services (step 9).
     - Its cloud-only pieces (OAuth, household choice, sessions, signed webhooks) disappear. Its saved cloud
       player IDs map to RINCON UUIDs, to be checked on hardware when it moves.

## 12. Review log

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
  works.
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
