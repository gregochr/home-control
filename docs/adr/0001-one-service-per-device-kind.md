# ADR-0001: One service per device kind; services never call each other

## Status

Accepted, 2026-12-05, by the owner (`CLAUDE.md`, "Goal" and "Architecture"; `AGENTS.md`, "Deliberate decisions").

Notes: true in the code today. Each service's ArchUnit test forbids depending on the other service's packages
(`SonosArchitectureTest` and `HueArchitectureTest` ban `org.gregochr.home.hue..`, `…sonos..` and `…deck..`), and
neither service's pom depends on the other. deck-adapter does not exist yet (step 5a).

Note, 2026-12-27: `music-service` (ADR-0041) has the shape of a device service but owns a source of things to play,
not a device. It calls no other service, so this decision stands.

## Context

The repository is the start of a long-lived smart home platform. Sonos and Hue come first; heating, a doorbell and
other devices follow, and Apple Home is a likely future client. Today each home app (CineLight, liminal) carries
its own device client, with its own bugs: CineLight's Hue client trusts every certificate and has no timeouts, and
liminal uses the Sonos cloud API.

Devices have awkward connection rules. A Sonos speaker keeps one event subscription per service for each callback
address, so two processes subscribing from one host replace each other's subscriptions. The Hue bridge allows about
one group command a second, shared by everyone. Both need discovery, reconnects and health tracking. If every app
talked to the devices, every app would have to get all of that right, and they would fight over the same limits.

## Decision

- **One local service per kind of device**, each holding the only connection to its devices: discovery, event
  subscriptions, reconnects, TLS checks and rate limits all live inside it. Clients never talk to a speaker or the
  bridge directly.
- **Services never call each other.** Anything that combines devices (a "movie mode", the deck, a HomeKit bridge,
  correlating `rooms/lounge` in Sonos with `rooms/lounge` in Hue) is a client of the services, not part of them.
- A new device type is a new module that adds resource kinds under the shared shape (ADR-0004), not new
  conventions.
- One bridge or household per service instance; a second would be a second instance with its own configuration.

## Options considered

- **One service per device kind (chosen).** Clear ownership of each device's connection, limits and failure modes;
  a service can be restarted, deployed or replaced alone; a new device type touches nothing else. Cost: more
  processes and more API surface; anything cross-device has to live in a client.
- **One "home" service for every device.** One process and one API, and cross-device features (a movie mode) could
  be built in. But every device's failure modes share one process and one release, and the service grows a new
  domain with each device. The owner rejected it in favour of real boundaries.
- **A shared client library used by each app** (what `hue-java-client` is today). No new process, but every app
  still holds its own connection, so subscriptions and rate limits are contested, and a fix needs every app
  rebuilt.
- **Services that call each other** for cross-device features. Convenient for a movie mode, but it creates a
  dependency graph between services, so one device's outage reaches another's API, and it hides cross-device
  policy inside a device service.

## Consequences

- Good: each service is small and its rules are local (the Sonos lock layer, the Hue limiter). A device's outage
  never reaches another service. Clients get one behaviour for each device, so CineLight and liminal stop carrying
  their own clients when they move (PLAN step 9).
- Good: the identity of a resource includes its service (`hue:rooms/lounge`), so a combining client can merge
  states without collisions.
- Bad: no cross-device feature exists until a client builds it. The deck, a HomeKit bridge and an admin screen each
  keep their own mapping between Sonos and Hue rooms.
- Bad: "Services don't correlate rooms" means two clients may map rooms differently. Accepted for v1; a combining
  client can be shared later.
- Risk accepted: more moving parts on one box (see ADR-0002 for the process cost).

## Related

- `CLAUDE.md`, "Goal" and "Architecture"; `docs/PLAN.md` §2 and §3.1 ("one bridge or household per service
  instance", "services don't correlate rooms").
- `AGENTS.md`, review focus 5 (layering).
- ADR-0002 (three apps), ADR-0004 (the shared shape), ADR-0012 (the deck as a client), ADR-0022 (the admin app as a
  client).
