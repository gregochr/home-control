# ADR-0041: A service that owns a source, not a device, keeping its list in a file

## Status

Accepted, 2026-12-27, by the owner (planned and reviewed in `docs/STEP-12B.md`, 2026-12-26).
Notes: built in 12.3b.1 (the module, the file, the list, state, events, catalogue). It is not in `compose.yaml` yet
(12.3b.2). Search and artists came with 12.3c.1 ([ADR-0042](0042-apples-public-search.md)); art is not built (ADR-0042).

## Context

The owner uses music every working day, and a client (the deck, later liminal) needs one place that says what there is
to play. What plays is separate from where it comes from (ADR-0040): sonos-service plays an item, and nothing outside it
should depend on Sonos favourites (owner, 2026-12-24). The list is not a device: there is nothing to discover, to
subscribe to or to command. There is no login yet, so no write API (CLAUDE.md, out of scope for v1).

## Decision

- **A service of its own, `music-service`** (port 8785), on the starter, with the shape of every service: resources
  `entries/{key}` and `library/home`, `GET /v1/state`, `/v1/events`, `/v1/catalogue`, `gone` for what is removed and
  `catalogue-changed`. A new resource kind, no new convention, so a client follows it as it follows a device.
- **It plays nothing, calls no other home service and takes no commands.** The starter's behaviour is unchanged: the
  service supplies an executor and a projection that refuse everything, and an ArchUnit rule keeps the queues in
  `config`.
- **Nothing that plays needs it at that moment:** a client keeps the item beside the key and sends it to the player.
- **The list is a file**, `music/music.yaml`, edited on the box. It is read every few seconds, and new content is used
  only when two reads running are the same. A wrong file changes nothing while running and is state (`stale`,
  `incomplete`, `problems` with line, key and a fixed reason), never ill health (ADR-0016): that would roll back a
  whole release for a typing mistake. A client treats an entry as removed only while the list is `ok`.
- **Until a right file has been read since the start the list is `incomplete`:** the right entries of the latest wrong
  file are served, with any entry already served that it lacks or has wrong, so a file that is missing, unreadable or
  not YAML leaves what was served and nothing goes `gone`. New entries are added only up to 200 served. `stale` (a wrong
  file after a right one) serves the last right list unchanged.
- The file is read with SnakeYAML's `compose` into nodes, never objects, which gives each mistake its line.

## Options considered

- **The list in each client** (deck config, liminal's settings). No new service, but each client keeps and edits its
  own copy, and search and names would be written in each.
- **The list inside sonos-service.** It would tie the source to one player, and the service would call Apple.
- **A database and a write API.** Needs a login first, which v1 does not have.
- **A plain config section read at start.** Every change would need a restart, and a mistake would stop the service.
- **The chosen one:** a service with the shared shape and a file.

## Consequences

- The deck, the admin app and later liminal follow one list and see changes as events.
- A fifth process to build, deploy and keep within the release unit (ADR-0023).
- The owner edits a file over SSH until a page with a login exists.
- A file cut exactly at a line end and left to stand is valid YAML and would be taken; the two-reads rule narrows that
  to a writer that stops part way for longer than a read period.

## Related

[STEP-12B](../STEP-12B.md), [ADR-0001](0001-one-service-per-device-kind.md),
[ADR-0016](0016-process-only-health-watchdog.md), [ADR-0040](0040-an-item-is-provider-type-and-id.md),
[API](../API.md).
