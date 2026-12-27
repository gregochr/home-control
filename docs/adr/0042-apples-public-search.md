# ADR-0042: Apple's public search and lookup, within its limit, with no account

## Status

Accepted, 2026-12-27 (planned and reviewed in `docs/STEP-12B.md`, 2026-12-26). Built in 12.3c.1: search and artists.
Art (12.3c.2) is not built (decided 2026-12-27); the owner can reopen it.

## Context

The list names Apple Music albums, tracks and playlists by id. The owner wants to search for one and to see its artist.
No login, token or developer account is held for any provider (STEP-12B section 1). Apple documents two public
addresses that need none, `itunes.apple.com/search` and `/lookup` (the iTunes Search API).

## What Apple says (read 2026-12-27, <https://performance-partners.apple.com/search-api>)

- About 20 calls a minute, "subject to change"; large sites should cache.
- `limit` 1 to 200, default 50; `country` defaults to the United States.
- **Promotional content** (which covers artwork and previews) may be used only on pages that promote the content it
  comes from, next to a "Download on iTunes" or "Download on App Store" badge; previews are streamed, never saved; not
  for independent entertainment or to promote other goods; removed if Apple asks.
- Playlists are not among the things it can search or look up.

## Decision

- Use both addresses, from one package (`apple`), which alone may use `java.net.http`. The host is compiled in, HTTPS,
  no redirects, no proxy. 5 s and 1 MB a call. `country` on every call.
- **Stay well inside the limit:** one call at a time, at most 10 searches and 5 lookups in any minute, an equal search
  answered from what is held for a day, and lookups asked for many ids at once.
- **`music.country` is optional.** Without it Apple is never called (ADR-0023: a required key would stop the service
  at a release).
- **Nothing depends on Apple.** Whatever it does, the list, its status, the health check and the file reader are not
  touched. A name once known is kept. Nothing Apple says is written to disk, and nothing that was asked is logged above
  debug.
- **No artwork** (decided 2026-12-27). Only names are read. Artwork is promotional content, and Apple's terms do not
  clearly allow our use (a private admin page, no store badge), so step 12.3c.2 is not built: an entry's `art` stays
  null and music-service has no art endpoint. The picture of what a room is playing still comes from the speaker,
  through sonos-service (ADR-0030). The owner can reopen this.

## Options considered

- **The Apple Music API** with a developer account: playlists too, but a paid account and a key to keep (rule 5).
- **Reading playlist web pages:** a redirect, 500 KB and an HTML parser, for a name the entry already has.
- **No search at all:** share links only. The lists can be kept that way, and still can.

## Consequences

- Search works only while Apple answers these addresses; if it withdraws them, share links still work.
- The limit is shared by everything on the box's public address.

## Related

[STEP-12B](../STEP-12B.md), [ADR-0023](0023-release-as-one-unit.md),
[ADR-0041](0041-a-service-that-owns-a-source.md), [API](../API.md).
