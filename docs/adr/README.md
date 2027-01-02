# Architecture decision records

An architecture decision record (ADR) is a short note that captures one significant decision: the forces at play,
what was chosen, what else was on the table, and what the choice costs. Here they record decisions that are
already taken. The detail stays where it lives today (`CLAUDE.md`, `docs/PLAN.md`, the `docs/STEP-*.md` plans and
`AGENTS.md`); an ADR is the place to read **why**, and points at the detail rather than copying it.

An ADR is written for a reader who arrives later: a new device service, a new client, a reviewer, or the owner a
year from now asking "why is it like this?".

## What gets an ADR

A decision gets an ADR when changing it later would be expensive or would surprise someone:
- the shape of a service, an API, an event or a process boundary;
- a concurrency or ordering rule that other code relies on;
- a security or trust boundary;
- a build, release or working-process rule that every change must follow.

A detail that one step's plan owns (a timeout value, a field name, a fixture) does not; it stays in that plan.
`AGENTS.md`'s "Deliberate decisions" list is the reviewers' checklist; where an entry there has an ADR, it links to
it.

## Template

```markdown
# ADR-NNNN: Title

## Status

Accepted, YYYY-MM-DD, by the owner | planning (who took it, and where it is recorded).
Notes: where the code or the docs differ from the decision, or what is not built yet.

## Context

The forces at play: the problem, the constraints, what was known at the time.

## Decision

What was decided, in a few sentences or bullets.

## Options considered

Each option with its trade-offs, including the chosen one.

## Consequences

Good and bad, including the risks accepted.

## Related

Links to PLAN sections, STEP files and other ADRs.
```

Rules for the text: 40 to 120 lines, lines at most 120 columns outside tables and code blocks, British spelling,
and no identifiers (the repository is public: no addresses other than `127.0.0.1` or documentation ranges, no MAC,
RINCON, household or bridge ids, serials, tokens or real names).

## Index

| # | Title | Status | Date |
|---|---|---|---|
| [0001](0001-one-service-per-device-kind.md) | One service per device kind; services never call each other | Accepted | 2026-12-05 |
| [0002](0002-three-apps-one-maven-repo.md) | Three Spring Boot apps in one Maven multi-module repo | Accepted | 2026-12-05 |
| [0003](0003-spring-free-platform-core-and-starter.md) | A Spring-free platform-core plus a Spring Boot starter | Accepted | 2026-12-05 |
| [0004](0004-uniform-resource-command-state-shape.md) | One resource, command and state shape for every service | Accepted | 2026-12-05 |
| [0005](0005-async-commands-per-resource-queues.md) | Asynchronous commands on bounded per-resource queues | Accepted | 2026-12-05 |
| [0006](0006-sonos-household-lock-layer.md) | The Sonos lock layer: topology, coordinator and volume locks | Accepted | 2026-12-05 |
| [0007](0007-hue-bridge-fifo-limiter.md) | One FIFO spacing limiter per Hue bridge | Accepted | 2026-12-05 |
| [0008](0008-sse-events-snapshot-epoch-seq.md) | Server-sent events: snapshot first, epoch and seq, resume | Accepted | 2026-12-05 |
| [0009](0009-rfc-9457-problem-json.md) | RFC 9457 problem JSON with URN types | Accepted | 2026-12-05 |
| [0010](0010-local-sonos-upnp-in-house-client.md) | Local Sonos UPnP with a client written here | Accepted | 2026-12-05 |
| [0011](0011-hue-clip-v2-pinned-trust.md) | Hue CLIP v2: pinned root, bridge-ID check, key file, no discovery | Accepted | 2026-12-05 |
| [0012](0012-companion-on-host-deck-adapter.md) | Companion on the host; buttons call services; the adapter pushes | Accepted | 2026-12-05 |
| [0013](0013-host-networking.md) | `network_mode: host` for every container | Accepted | 2026-12-05 |
| [0014](0014-lan-boundary-no-auth.md) | No authentication beyond the LAN and Tailscale boundary | Accepted | 2026-12-05 |
| [0015](0015-discovered-keys-pinned-by-hashed-id.md) | Discovered resources, name-derived keys, pins by hashed id | Accepted | 2026-12-05 |
| [0016](0016-process-only-health-watchdog.md) | Process-only health and an in-process watchdog | Accepted | 2026-12-05 |
| [0017](0017-hard-gates-from-day-one.md) | Every quality gate hard from day one, with no suppressions | Accepted | 2026-12-05 |
| [0018](0018-openapi-plus-pact-contracts.md) | OpenAPI as the published contract, Pact for consumers | Accepted | 2026-12-05 |
| [0019](0019-opus-plans-sonnet-implements.md) | Opus plans, Sonnet implements | Accepted | 2026-12-05 |
| [0020](0020-nits-ledger-and-get-it-right.md) | The nit ledger, and getting it right over speed | Accepted | 2026-12-07 |
| [0021](0021-curved-ramps-in-services.md) | Curved ramps belong to the services | Accepted | 2026-12-05 |
| [0022](0022-admin-app-read-only-client.md) | The admin app is a separate, read-only client | Accepted | 2026-12-08 |
| [0023](0023-release-as-one-unit.md) | A release is one unit, deployed by script and rolled back whole | Accepted | 2026-12-05 |
| [0024](0024-old-libraries-unchanged.md) | The old client libraries stay unchanged | Accepted | 2026-12-05 |
| [0025](0025-sonos-lease-counts-on-both-clocks.md) | A Sonos subscription lease has ended when either clock says so | Accepted | 2026-12-09 |
| [0026](0026-architecture-checks-fail-the-build.md) | Layering, cycles, the client rule and dependency analysis fail the build | Accepted | 2026-12-09 |
| [0027](0027-wall-clock-owners.md) | Elapsed time is monotonic; the wall clock has named owners | Accepted | 2026-12-09 |
| [0028](0028-api-breaking-change-enforcement-from-v1.md) | API breaking-change enforcement starts at v1.0.0 | Accepted | 2026-12-10 |
| [0029](0029-admin-app-server-rendered-read-on-request.md) | The admin app's pages: server-rendered, no JavaScript, read on request | Accepted | 2026-12-11 |
| [0030](0030-artwork-proxy.md) | The artwork proxy | Accepted | 2026-12-11 |
| [0031](0031-sonos-discovery-over-mdns.md) | Find Sonos speakers over mDNS as well as SSDP | Accepted | 2026-12-13 |
| [0032](0032-art-from-outside-hosts.md) | Art from outside hosts | Accepted | 2026-12-13 |
| [0033](0033-long-running-commands.md) | Long-running commands | Accepted | 2026-12-15 |
| [0034](0034-one-checked-redirect-for-outside-art.md) | One checked redirect for outside art | Accepted | 2026-12-16 |
| [0035](0035-event-history-and-kafka-sandbox.md) | Event history is a table fed from SSE; Kafka is a learning sandbox outside the platform | Accepted (not built) | 2026-12-16 |
| [0036](0036-relative-brightness-by-the-bridge.md) | Relative brightness is done by the bridge | Accepted | 2026-12-22 |
| [0037](0037-radio-relay-in-sonos-service.md) | sonos-service relays radio to hide cut connections | Accepted | 2026-12-22 |
| [0038](0038-restart-after-a-speaker-rejoins.md) | A room stopped by a speaker rejoining its pair is started again | Proposed (on hold) | 2026-12-24 |
| [0039](0039-a-pause-may-wait-and-a-later-play-wins.md) | A pause may wait 30 s, and a later play wins | Accepted | 2026-12-26 |
| [0040](0040-an-item-is-provider-type-and-id.md) | An item is a provider, a type and an id, apart from what plays it | Accepted | 2026-12-26 |
| [0041](0041-a-service-that-owns-a-source.md) | A service that owns a source, not a device, keeping its list in a file | Accepted | 2026-12-27 |
| [0042](0042-apples-public-search.md) | music-service uses Apple's public search and lookup, within its limit, with no account | Accepted | 2026-12-27 |
| [0043](0043-only-a-check-counts-silence.md) | Only a check counts silence against a speaker | Accepted | 2026-12-27 |
| [0044](0044-sqlite-event-history.md) | The event history is SQLite in its own module; a roll-back leaves a newer file alone | Accepted | 2026-12-27 |
| [0045](0045-a-service-says-what-it-does-not-know.md) | A service says what it does not know; null means empty | Accepted | 2026-12-28 |
| [0046](0046-platform-client-holds-what-clients-share.md) | platform-client holds what clients of the services share | Accepted | 2026-12-28 |

## Adding an ADR

1. Take the next number. Numbers are never reused, even for a rejected or withdrawn ADR.
2. Copy the template into `docs/adr/NNNN-kebab-title.md` and fill it in. Write the options that were really
   considered, not exotic ones, and state the risks accepted.
3. Add a row to the index above.
4. If the decision changes `CLAUDE.md`, `docs/PLAN.md`, a STEP plan or `AGENTS.md`, change them in the same PR, and
   link the `AGENTS.md` "Deliberate decisions" entry to the ADR.
5. Add a `changelog.d/` entry (category `Docs`), as for every PR.

An ADR is written in the same PR as the plan that takes the decision, so a reviewer sees both together.

## Superseding an ADR

An accepted ADR is not rewritten to say something else. When a decision changes:
1. write a new ADR that states the new decision and says which one it replaces, and why;
2. change the old one's status to `Superseded by ADR-NNNN (YYYY-MM-DD)` and leave its text alone;
3. update both rows in the index.

Corrections that don't change the decision (a broken link, a code-versus-docs note, a date) may be edited in
place. A decision that is narrowed rather than replaced may be amended with a dated note under its status.
