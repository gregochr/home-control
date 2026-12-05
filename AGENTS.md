# AGENTS.md — review rules for home-control

Local device services (Sonos, Hue, more to come) and their clients. Java 25, Spring Boot 4.1, one Maven
multi-module repo. Reviewers (Codex, Claude, people) check every PR against these rules. Read `CLAUDE.md` for the
decided architecture and `docs/PLAN.md` for the API and event detail before flagging a design choice.

## Code Review Rules

Report prioritised findings with `file:line` references: **P0** crash, data loss or security; **P1** correctness;
**P2** the rest. State what you did not examine. Style, formatting, Javadoc presence, size and complexity are
gated by Checkstyle, SpotBugs and SonarCloud in CI: don't spend findings on them.

Focus on:

1. **Concurrency.** Commands run on per-device queues (virtual threads). Look for commands for one Sonos group or
   one bridge that could run out of order or in parallel, state updated from two threads without a guard, and
   blocking device calls on a request thread (endpoints must enqueue and return 202).
2. **Device failure.** A speaker or the bridge can vanish at any moment. Every device call needs a timeout; a
   failure must mark the device offline, never crash a queue or leak a subscription. Offline-at-enqueue is 503.
3. **Event subscriptions.** Sonos UPnP subscriptions must be renewed before they expire and cancelled on shutdown;
   the Hue event stream must reconnect. Look for subscriptions that are never renewed, renewed twice, or leaked.
4. **API contract.** Paths are under `/v1`. A change to a request, response or event payload must update
   `docs/PLAN.md` (until `docs/API.md` exists) and the Pact tests in the same PR. A breaking change needs `/v2`.
5. **Layering.** Services never depend on each other. `client`/`upnp` packages import no Spring. Anything that
   combines devices belongs in a client (such as `deck-adapter`), not in a service. ArchUnit enforces most of this;
   flag what it can't see.
6. **Security.** No secrets in code, logs, responses or test fixtures (the Hue key comes from env). Hue TLS
   verification must not be weakened. XML from speakers is untrusted: parsers must disable external entities.
7. **Tests.** New behaviour has tests that would fail without it. Flag broad Mockito `any()` / `lenient()`,
   assertions that only check "not null", and tests that sleep instead of waiting on a condition.
8. **Changelog.** Every PR adds a `changelog.d/YYYYMMDD-<slug>.md` entry.

## Deliberate decisions — do NOT flag these as bugs

- The local Sonos UPnP API is used, not the Sonos cloud API, and the client is written here rather than taken
  from a library (no maintained Java library exists).
- Hue and Sonos are separate services even though both are small: each owns its devices' connections.
- Companion is reached through its legacy `POST /api/custom-variable/<name>/value` endpoint: the 5.1 REST API has
  no custom-variable route yet.
- `network_mode: host` in `compose.yaml`: SSDP multicast and Sonos event callbacks need it.
- No authentication: the services are LAN/Tailscale-only for v1.
