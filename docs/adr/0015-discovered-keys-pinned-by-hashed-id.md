# ADR-0015: Discovered resources, name-derived keys, pins by hashed id

## Status

Accepted, 2026-12-05, by the owner (PLAN §11 Q3, "all of them", and O9). Pins by hashed id, never-unregistered
resources (`gone`) and scene keys `<group>_<scene>` were detailed in `docs/STEP-3.md` (2026-12-06, owner default
O19) and reused for Sonos in `docs/STEP-4.md` (2026-12-07).

Notes: matches the code: `KeyDerivation` and `DeviceIds` in `platform-core` (16 hex characters of SHA-256 over a
service prefix plus the raw id), `PinChecks`, and `gone: true` in both services. STEP-2 (2b.1) still says a
vanished resource is marked `online: false`; the services report `gone: true` instead, as STEP-3 and STEP-4 decided.

## Context

The owner wanted every room, zone, scene and favourite available, and adds favourites over time, so configuring
each one by hand would always lag. Clients need stable names: a deck button, a CineLight setting or a HomeKit
accessory keyed on `front_room` must not break when someone renames the room in the Hue app. Raw device ids
(Sonos `RINCON_…` ids, Hue UUIDs) are stable but must not leave the service (the repository and API output are
public-safe), and are unreadable. Nothing is persisted at run time. The platform's queues cannot be unregistered.

## Decision

- **Discover everything** from the devices: rooms, zones, scenes, lights and favourites. Configuration only
  overrides.
- **Keys follow names by default**: NFKD, strip marks, lowercase, runs of other characters become `_`, trimmed; none
  if empty, starting with a digit or over 32 characters. Hue scene keys are `<groupkey>_<scenekey>`. A rename changes
  the key; the service logs it and emits `catalogue-changed`.
- **A key that clients rely on is pinned** in config to the resource's **hashed id** (shown in `GET /v1/catalogue`
  and in each resource's `reported.id`), so a pinned key survives any rename. A pin also renames.
- **Collisions are unresolved, never guessed**: two resources deriving one key are both unresolved (404 on use,
  listed in `unresolved`) unless pinned. Bad pins (duplicates, invalid keys or ids) fail startup; a pin that matches
  nothing is listed, not fatal.
- **Resources are never unregistered**: one that leaves the device reports `gone: true` and its commands get 404
  until restart; it comes back if the device does. A sleeping portable speaker is offline (503), not gone.
- No cross-service registry (ADR-0001).

## Options considered

- **Discovery with name-derived keys and id pins (chosen).** New devices appear without a config change; a client
  that needs stability pins; raw ids never leave. Cost: unpinned keys can change under a client, and a rename shows
  two entries (old `gone`, new) until restart.
- **Configured names only** (plan v1's room maps). Stable and explicit, but every new favourite or scene needs a
  config edit and a restart, and names in config must match device names exactly.
- **Permanent keys assigned on first sight** (the API review's first proposal). Stable without config, but needs
  persistence, which the services avoid; rejected for pins (O9).
- **Raw device ids as keys.** Stable, but unreadable, and they leak identifiers the project keeps private.
- **A platform `unregister`.** Cleaner state after a removal, but it touches queue, state store and subscriber
  invariants; deferred, since `gone` until restart is enough.

## Consequences

- Good: the catalogue is the source for pinning, and `reported.id` lets any client tell a rename from a new device.
- Good: the deck, CineLight and a future HomeKit bridge have one rule: pin what you rely on.
- Bad: an unpinned client breaks on a rename; SETUP tells the owner to pin every key the deck uses.
- Bad: `gone` resources accumulate until restart (bounded by renames and removals).
- Risk accepted: the hash is truncated to 64 bits; a collision between two of one household's devices is negligible.

## Related

- `docs/PLAN.md` §3.1 (identity and keys), §4 (pins), §5.3, §6.4, §11 Q3 and O9; `docs/STEP-3.md` 3b ("Keys and
  pins", "Registration"); `docs/STEP-4.md` 4.0 and 4c ("Keys, ids and pins").
- `AGENTS.md` deliberate decisions on pins and `gone`.
- ADR-0001, ADR-0004.
