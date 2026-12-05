# Plan: Sonos and Hue services with a Stream Deck adapter

Status: **awaiting approval** (2026-12-05). The decided architecture is in `CLAUDE.md`; this file holds the detail.

## Research notes

- **Companion 5.1.3.** `POST /api/custom-variable/<name>/value` sets a variable; a `text/plain` body is the most
  reliable form. An unknown variable gets 404 `Not found` (from `companion/lib/Service/HttpApi.ts` at v5.1.3), so
  the variables must be created in Companion first. The new 5.1 REST API (`/api/v2`, bearer token) does not cover
  custom variables yet. The companion-pi installer needs Ubuntu 22.04+ on amd64 or arm64; it creates a `companion`
  user, a `companion` systemd unit and udev rules.
- **Hue CLIP v2** (from the community OpenHue OpenAPI spec; Signify's own docs need a login):
  - scene: `PUT /clip/v2/resource/scene/{id}` with `{"recall":{"action":"active","duration":ms}}`
  - room: `PUT /clip/v2/resource/grouped_light/{id}` with `on`, `dimming.brightness`, `color_temperature.mirek`,
    `dynamics.duration`
  - all-off: the same on the grouped_light owned by the `bridge_home` resource
  - events: `GET /eventstream/clip/v2` (SSE, `Accept: text/event-stream`), about one batch per second at most
  - TLS: the certificate chains to a Signify root CA and its CN is the bridge ID, not the IP. To be checked against
    the real bridge.
- **Sonos.** No maintained Java library exists for the local API. `sonos-java-client` uses the cloud API (OAuth,
  public webhook callback), so it does not fit. The local API is SOAP over HTTP on port 1400 and is small enough to
  write.
- **hue-java-client** has uncommitted work in `~/IdeaProjects/hue-java-client` (rooms, on/off, brightness). Its code
  is the starting point for `hue-service`'s client; that repo itself is not changed.

## Layout

```
pom.xml                         parent (Java 25, Spring Boot 4.1, shared plugin and quality-gate config)
build-config/                   checkstyle.xml, spotbugs-exclude.xml, dependency-check suppressions
platform-common/                the shape every device service shares (a library, not an app)
  src/main/java/org/gregochr/home/platform/
    command/    per-key ordered queues on virtual threads, stale-command drop, 202 responses
    events/     SSE broadcaster: snapshot on connect, change events, heartbeats
    web/        problem JSON, unknown-name 404, device-offline 503
    state/      versioned state store with change listeners
    health/     device-reachability health indicators
sonos-service/
  src/main/java/org/gregochr/home/sonos/
    api/        controllers, error handling
    config/     SonosProperties (validated record)
    core/       per-group command queues, state store, SSE broadcaster
    upnp/       Spring-free client: SSDP discovery, SOAP calls, topology, favourites,
                DIDL metadata, GENA subscriptions, NOTIFY listener, XML parsing
  src/test/...  unit tests, saved Sonos XML in resources/fixtures
hue-service/
  src/main/java/org/gregochr/home/hue/
    api/  config/  core/
    client/     CLIP v2 client (from hue-java-client), event-stream reader, TLS checks
deck-adapter/
  src/main/java/org/gregochr/home/deck/
    config/     DeckProperties, variable mapping
    events/     SSE clients for both services, with reconnect
    companion/  variable pusher (diff, resync, missing-variable warnings)
companion/      exported Companion config + README
docs/           PLAN.md, SETUP.md, API.md
config.example.yaml  .env.example  Dockerfile  compose.yaml
```

One Dockerfile with a build argument picks the module; three compose services, all `network_mode: host`.

## sonos-service (port 8781; event listener on 3400)

| Method and path | Action |
|---|---|
| `POST /rooms/{room}/play`, `/pause`, `/playpause` | Transport, sent to the room's group coordinator |
| `POST /rooms/{room}/next`, `/previous` | Track skip |
| `POST /rooms/{room}/volume/up`, `/volume/down` | Step that room's volume by `volume_step` |
| `PUT /rooms/{room}/volume` `{"value":0-100}` | Set volume |
| `POST /rooms/{room}/group` `{"to":"<room>"}` | Join another room's group; `to` defaults to `default_coordinator` |
| `POST /rooms/{room}/ungroup` | Leave the group and play alone |
| `POST /rooms/{room}/group/toggle` | Join the default coordinator, or leave if already grouped |
| `POST /rooms/{room}/favourites/{name}` | Play a Sonos favourite (a configured alias or its exact name) |
| `POST /rooms/{room}/stream` `{"url":"…","title":"…"}` | Play a stream URL (for liminal) |
| `GET /rooms/{room}` | One room's state |
| `GET /state`, `GET /events`, `GET /health` | Snapshot, SSE stream, health |

Room state: `name`, `online`, `coordinator`, `members`, `playback` (`PLAYING`, `PAUSED`, `STOPPED`, `TRANSITIONING`),
`volume`, `muted`, `track` (`title`, `artist`, `album`), `source` (favourite or stream name when known).

Details:
- Volume presses are combined: queued up/down steps for a room collapse into one `SetVolume`.
- Commands older than 5 seconds are dropped rather than run, so a recovering speaker does not replay a burst.
- Subscriptions (AVTransport, RenderingControl, ZoneGroupTopology) renew at 80% of their timeout. When a renewal
  fails, the speaker is marked offline and rediscovered.
- Favourites come from `ContentDirectory Browse FV:2`, cached and refreshed on a `ContainerUpdateIDs` event. Radio
  and track favourites use `SetAVTransportURI`; playlist and album favourites go through
  `RemoveAllTracksFromQueue`, `AddURIToQueue` and play from the queue.

## hue-service (port 8782)

| Method and path | Action |
|---|---|
| `POST /rooms/{room}/on`, `/off`, `/toggle` | Room on/off |
| `PUT /rooms/{room}/light` `{"on","brightness","mirek","transitionMs"}` | Set any of these together (for CineLight) |
| `POST /scenes/{scene}` `{"transitionMs"}` | Recall a scene; body optional |
| `POST /all-off` | Everything off via the `bridge_home` group |
| `GET /state`, `GET /events`, `GET /health` | Snapshot, SSE stream, health |

Room state: `name`, `on`, `brightness`, `activeScene`. Plus `bridge.online`. Rooms and scenes are looked up by name
at start-up and when the bridge reports a change, then cached by ID.

## Shared behaviour (provided by platform-common)

- **Versioning.** Every path in the tables above sits under `/v1` (for example `POST /v1/rooms/lounge/play`).
  A breaking change means a `/v2` beside it, not an edit to `/v1`.
- **OpenAPI.** Each service publishes its OpenAPI document at `/v3/api-docs` (springdoc), and `docs/API.md` links to
  it. This is what future clients (an Apple Home bridge, heating automations) build against.
- **Responses.** 202 `{"accepted":true}` for queued commands; 400 for bad input; 404 `{"error":"unknown room"}`;
  503 when the device is already known to be offline. Errors use RFC 9457 problem JSON.
- **Events.** `GET /events` sends `event: snapshot` with the full state on connect, then `event: room` (or
  `event: bridge`) with the full state of whatever changed, plus a comment heartbeat every 15 seconds.
- **Logging.** JSON lines (Spring Boot structured logging), with `room`, `command` and `device` fields.
- **No auth.** LAN/Tailscale only, as before.

## deck-adapter (port 8783)

- Follows `/events` on both services and reconnects with backoff. On reconnect, the snapshot rebuilds its view.
- Maps state to Companion variables and pushes only values that changed. It pushes everything again every 60 seconds
  and after reconnecting, which covers Companion restarts.
- A 404 from Companion is logged once per variable name ("create it in Companion"). Companion being down is logged
  once until it comes back.
- Variables, using the config room keys:

| Variable | Value |
|---|---|
| `sonos_<room>_playing` | `1` / `0` |
| `sonos_<room>_track` | `Artist – Title`, cut to 40 characters |
| `sonos_<room>_volume` | `0`–`100` |
| `sonos_<room>_grouped` | `1` / `0` |
| `sonos_<room>_online` | `1` / `0` |
| `hue_<room>_on` | `1` / `0` |
| `hue_scene_<scene>_active` | `1` / `0` |
| `hue_online` | `1` / `0` |

- `GET /health` reports whether each event stream and Companion are reachable.

## Config (`config.yaml`, mounted into all three; secrets from env)

```yaml
sonos:
  port: 8781
  event_port: 3400
  advertise_ip: ""             # IP the speakers call back on; blank = auto-detect
  static_ips: []               # used when SSDP finds nothing
  volume_step: 3
  default_coordinator: lounge
  rooms:                       # key: Sonos room name
    lounge: "Living Room"
    kitchen: "Kitchen"
  favourites:                  # alias: exact Sonos favourite name
    radio6: "BBC Radio 6 Music"

hue:
  port: 8782
  bridge_ip: 192.168.1.10
  bridge_id: "001788fffeXXXXXX"
  app_key: ${HUE_APP_KEY}
  verify_tls: true
  rooms:                       # key: Hue room name
    lounge: "Living room"
  scenes:                      # key: room key + Hue scene name
    movie: {room: lounge, name: "Relax"}

deck:
  port: 8783
  companion_url: http://localhost:8000
  sonos_url: http://localhost:8781
  hue_url: http://localhost:8782
  resync_seconds: 60
```

Validated at start-up: a missing key or an unknown room reference stops the app with a clear message.

## Tests

- **Unit:** command queues (ordering, volume combining, stale drops), state store, Companion diffing, with the
  device clients mocked.
- **Sonos parsing:** zone group topology, `LastChange` events, favourites (DIDL-Lite) and SOAP faults, from saved XML.
- **Hue client:** request bodies and response handling against WireMock; event-stream parsing; certificate check
  against a test CA.
- **Service API contracts: Pact** (pact-jvm 4.7.7, which has a Spring 7 provider module).
  - Consumer tests in deck-adapter write pacts for what it uses: `GET /state` on both services, and the event
    payloads as Pact message interactions. Pact does not model an SSE stream, so the messages cover each `snapshot`,
    `room` and `bridge` payload; a separate test covers the stream framing.
  - Provider verification in sonos-service and hue-service replays those pacts against the real controllers and
    event serialiser, with the device clients mocked and provider states such as "room lounge is playing".
  - Pact files are shared through the filesystem inside this repo for now. When CineLight and liminal become
    consumers, add a Pact Broker (self-hosted in Docker) so their pacts are verified here too.
  - The REST endpoints the adapter doesn't call (commands, used by Companion buttons) also get MockMvc tests for
    status codes and bodies, since Companion can't publish pacts.
- **Companion contract:** Companion isn't ours, so there's no provider to verify a pact against. WireMock asserts
  the exact method, path, `Content-Type: text/plain` and body, and the 404 handling, based on Companion 5.1.3's
  source.
- **Fake devices:** WireMock stands in for a Sonos speaker (SOAP on port 1400) and the Hue bridge, so the services
  run end to end in tests without real hardware.

## Engineering standards

Copied from goldenhour (`~/IdeaProjects/goldenhour`, Java 25 and Spring Boot 4.1 too), with one difference:
goldenhour is paying down an existing codebase with budgets and ratchets, while this one starts clean, so every
limit is a hard failure from the first commit.

| Gate | Setting | Runs |
|---|---|---|
| Checkstyle (style) | goldenhour's `checkstyle.xml`: Javadoc on public API, naming, braces, 120 columns, tests included | `validate`, every build |
| Checkstyle (metrics) | file 500 lines, method 60, cyclomatic 12, NPath 200, class fan-out 25, 7 parameters; failing, not budgeted | `validate` |
| SpotBugs | effort Max, threshold High, FindSecBugs | `verify` |
| ArchUnit | `api → core → client` only; `client` and `upnp` packages import no Spring; services never depend on each other; `platform-common` depends on no service | `test` |
| JaCoCo | every class 95% lines and 90% branches, no exclusions without a written reason | `verify` |
| Changed-lines coverage | diff-cover, 90% of the lines a PR changes | CI, PRs |
| PIT | `STRONGER` mutators, 85% mutation score per module; on every PR while the codebase is small, moving to goldenhour's weekly sharded run if it gets slow | CI, PRs |
| SonarCloud | CI-based scan (not automatic analysis), so JaCoCo coverage is imported; "Sonar way" gate on new code must pass | CI, PRs and `main` |
| Pact | consumer tests in clients, provider verification in services | `verify` |
| OWASP Dependency-Check | fail at CVSS 7, needs an `NVD_API_KEY` secret | CI, PRs and weekly |
| CodeQL | Java, default queries | CI, PRs and weekly |
| Lint | actionlint (workflows), hadolint (Dockerfile), shellcheck (scripts), yamllint (compose and config) | CI |
| Dependabot | Maven, Actions and Docker weekly; minor and patch auto-merge once CI is green | weekly |

Also from goldenhour: `changelog.d/` fragments per PR, a CI-failure issue workflow, the Maven wrapper, and
conventional commit messages. Images are built in CI and pushed to GHCR, then deployed to `dockermacmini` over
Tailscale as CineFilm is.

SonarCloud is free only for public repositories, which is how goldenhour runs. A private repo would need a paid plan
or a self-hosted SonarQube. Nothing secret lives in the repo (keys come from env, and `config.example.yaml` holds
placeholders), so public is the simple choice.

## Roadmap after v1

- **CineLight and liminal move across.** CineLight swaps hue-java-client for `PUT /v1/rooms/{room}/light` and scene
  calls. liminal swaps the Sonos cloud API for the stream, volume and pause endpoints, and its pacts join the build
  (with a self-hosted Pact Broker at that point).
- **Apple Home.** Hue and Sonos already appear in Apple Home natively (the Hue bridge supports HomeKit and Matter,
  and Sonos speakers support AirPlay 2), so a bridge earns its place for what Apple Home can't see on its own:
  combined scenes such as "movie mode", and devices without native support. The likely shape is a
  `homekit-bridge` client built on HAP-Java (active, release 2.0.10 on 2026-12-04, the library openHAB uses),
  reading the services' `/events` and calling their commands. Matter (through matter.js) is the alternative to
  revisit then.
- **Apple's HomeView display** (reported, not announced by Apple as of 2026-12-05). Reports from August 2026 say it
  will have no App Store: only a curated set of Apple apps, including Home, plus widgets mirrored from the owner's
  iPhone. So the dependable way onto it is the Home app, which means the HomeKit bridge above. An iPhone app with
  widgets is a possible second route, but whether mirrored widgets can be interactive is unknown.
- **Heating, doorbell and more.** Each is a new module built on `platform-common`. Check first whether the hardware
  already speaks HomeKit or Matter, as that changes what the service needs to do.
- **Auth.** Once there are more clients, add a token per client in `platform-common` so every service gets it at
  once.

## Build order

1. Parent POM, every quality gate, CI workflows, Docker and compose skeleton, with a trivial module to prove the
   gates run (and fail when they should).
2. `platform-common`.
3. hue-service, starting from hue-java-client's code.
4. sonos-service: client and parsing first, then queues and endpoints.
5. deck-adapter.
6. `companion/`, `docs/SETUP.md`, `docs/API.md`.
7. Try it against the real bridge and speakers on `dockermacmini` (needs you).

Each step is its own PR with every gate green.

## Open questions

1. Is `dockermacmini` the target, on the same LAN as the speakers and bridge?
2. Original square Hue bridge or Bridge Pro? This affects the certificate check.
3. Which Sonos rooms, Hue rooms, scenes and favourites? Placeholders work to start.
4. Rename the repo and folder from `streamdeck` to `home-control`? I've used the new name in the docs only; renaming
   the folder is for you, as it would move this session.
5. ~~Make the GitHub repo public?~~ **Yes** (owner, 2026-12-05).
