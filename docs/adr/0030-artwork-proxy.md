# ADR-0030: The artwork proxy

## Status

Accepted, 2026-12-11, by the owner, who made the art endpoints permanent `/v1` API for any client and confirmed that
art on other hosts is never fetched (`docs/STEP-8.md`, "Owner decisions" 3 and 7). The proxy itself has been part of
step 8 since the API review of 2026-12-05 (ADR-0022); the rules here are STEP-8 plan v2, after design, security and
codebase-fit reviews.

Notes: nothing is built yet (PR 8.0). Speaker art in practice (header values, sizes, path prefixes, how much is
relative) is unknown until the owner's check 8e.3; the path allow-list, the types and the caps may need a follow-up.

## Context

Album art lives on the speakers, behind an `albumArtURI` that is a path on a speaker or a URL. The URI must never
leave sonos-service (ADR-0014: nothing replayable leaves a service), and a browser must never reach a speaker. So
the service has to fetch the image itself. That makes it the first endpoint where a service fetches something on a
client's behalf, with an address that came from the LAN: the classic shape of server-side request forgery. Every
other device call is a command on a queue; this one is a read that a page wants answered now.

## Decision

- **Two endpoints**, permanent `/v1` API: `GET /v1/favourites/{alias}/art` and `GET /v1/rooms/{room}/art` (a member
  answers with its coordinator's). Additive inside `/v1` and covered by ADR-0028's breaking-change rules.
- **The media sub-resource convention**: a resource's binary media is `GET /v1/{kind}/{key}/<media>`, versioned by
  an opaque id in the resource's state, revalidated with `ETag` and `If-None-Match`, its errors problem JSON whatever
  the `Accept`, and every response carrying `Cross-Origin-Resource-Policy: same-origin`, `X-Content-Type-Options:
  nosniff` and `Content-Security-Policy: default-src 'none'; sandbox`. A later device type (a doorbell snapshot)
  follows it.
- **Keyed art ids, not URIs.** Room state and catalogue favourites carry `art`: an HMAC-SHA-256 of the reference,
  truncated to 16 hex, keyed at each start and never configured or logged. Never an unkeyed hash, which a client
  could confirm a guessed URI against. Ids rotate at restart; clients revalidate.
- **"A speaker" is an unauthenticated LAN claim**, as for every UPnP call. The rules bound what such a claim can make
  the service fetch, not who made it: one path prefix (`/getaa?`), no dot segments or encoded separators; an absolute
  URL only as `http` with a strict dotted-quad host equal to a current player's address (never a name, so DNS is
  never asked); an address on the home subnet, never the tailnet or the host's own; no redirects, no proxy; JPEG or
  PNG only, checked on the bytes, with bounded dimensions, never decoded; 1 MiB and 3 s.
- **The DHCP TOCTOU is accepted**: the address is checked and then connected to separately, so a lease change in
  those milliseconds could reach the address's new holder with an art path.
- **Caching:** room art `no-cache` (the 304 path costs no device traffic and comes before the offline check);
  favourite art `private, max-age=300`; in the service a bounded cache (64 entries, 16 MiB) keyed by source speaker
  and art id, no-art cached 60 s and timeouts 10 s, with single flight.
- **A bounded blocking read on the request thread**, the one exception to "no blocking device call on a request
  thread" (which is about commands): at most 4 fetches at once and 1 per speaker, a 500 ms wait for a slot, at most
  16 waiters, then 503 `busy`. It takes no lock, no queue and no `DeviceReports`, and never marks a player offline.

## Options considered

- **The service fetches and serves the image, under these rules (chosen).** No URI or speaker address leaves the
  service. Cost: an SSRF surface that the rules and their tests must hold.
- **Give clients the art URI.** Simple, but breaks ADR-0014 and points browsers at speakers or outside hosts.
- **Fetch art from any host the metadata names** (radio logos, streaming art). More art, but an open fetcher driven
  by LAN-supplied data. Refused; those favourites show a lettered tile.
- **Fetch on a queue and answer 202.** Consistent with commands, but an image request needs the bytes, and a queue
  would put art behind commands.
- **Unkeyed hashes as ids.** Stable across restarts, but they let a client confirm a guessed URI.

## Consequences

- Good: any client, not only the admin app, can show art with plain HTTP caching.
- Good: a LAN page can neither embed an image cross-origin nor tell art from no-art by probing, and a body opened
  directly can run nothing.
- Bad: a request thread blocks for at most about 3.5 s; commands still answer 202 while every slot is held (tested).
- Bad: art on outside hosts is never shown; ids change on a restart.
- Risk accepted: the DHCP TOCTOU above, and that a device on the LAN can claim to be a speaker within these bounds.

## Related

- `docs/STEP-8.md` 8.0 (endpoints, order of checks, shape and fetch rules, cache, tests); `docs/PLAN.md` §5.1
  ("Artwork"), §3.5 and §10 step 8; `docs/H5-REVIEW.md` D27.
- ADR-0014 (amended 2026-12-11), ADR-0022, ADR-0028, ADR-0029.
