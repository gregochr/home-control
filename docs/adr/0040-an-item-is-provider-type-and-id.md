# ADR-0040: An item is a provider, a type and an id, apart from what plays it

## Status

Accepted, 2026-12-26, by the owner (music sources brought forward, and the direction that where music comes from is
separate from what plays it). Planned in `docs/STEP-12.md`.
Notes: built in 12.1a (sonos-service plays an item) and 12.1b (a room's state names its item). The speaker side comes
from SoCo and is unofficial. Probe 12.0 (2026-12-27) played the three forms as built; what it left untested is listed
in [STEP-12](../STEP-12.md) section 2.

## Context

Music is used every day, and until now a client could only play a Sonos favourite or a stream URL. A favourite is made
by hand in the Sonos app and is a Sonos thing, so a client that keeps one comes to depend on Sonos. Apple Music share
links play over the speakers' unofficial local interface, with the account added in the Sonos app and no password or
token held here. A shared playlist's id (`pl.u-...`) points to a person's playlist.

## Decision

- What to play is an **item**: a provider, a type and an id (`apple-music`, `playlist`, `album` or `track`), or a
  share link that the service turns into one. It names nothing of the player.
- `POST /v1/rooms/{room}/item` plays it. The service never fetches a link and never asks Apple anything.
- The item, its id patterns and the share-link reader are in `platform-core` (`core.media`), for every module that
  needs them ([ADR-0003](0003-spring-free-platform-core-and-starter.md), amendment).
- The table from an item to what a speaker is told lives in sonos-service's `device` package, one per provider. Any
  other player has a table of its own.
- An item **replaces** the queue, adding at the end and removing what was there only once the new tracks play. A
  favourite still appends, as `/v1` must not change.
- An id is checked by pattern before anything is built. It is not logged above debug, and never appears in the repo.

## Options considered

- **Only Sonos favourites.** Nothing to build, and every client keeps a Sonos name, made by hand in the Sonos app.
- **A player-specific address as the input.** Simple for the service, and every client learns Sonos's forms, which are
  unofficial and can change.
- **A search or a library in this service.** Needs an Apple developer account and a sign-in, and ties the source to
  one player. A music service of its own is planned instead (12.3).
- **The chosen one:** the item, with the player's form worked out where the player is.

## Consequences

- A button keeps one call with the item in its body, and it means the same thing to another kind of player.
- Another provider is a new table and a new pattern; `provider` already names it.
- A speaker update can break the addresses. The service then answers `unplayable`, and only the table changes.
- Replacing the queue loses what a person had queued in the Sonos app.
- A failure after the add leaves the old tracks in the queue beside the new ones until the next item play.

## Related

[STEP-12](../STEP-12.md), [API](../API.md), [ADR-0010](0010-local-sonos-upnp-in-house-client.md),
[ADR-0039](0039-a-pause-may-wait-and-a-later-play-wins.md).
