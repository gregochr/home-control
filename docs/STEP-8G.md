# Step 8g: one checked redirect for outside art

Owner decision, 2026-12-16 ("Yes, one checked hop"). This amends [ADR-0032](adr/0032-art-from-outside-hosts.md), which
never followed a 3xx; the decision is recorded in [ADR-0034](adr/0034-one-checked-redirect-for-outside-art.md). Planned
by Opus, reviewed through two adversarial lenses (security and SSRF; concurrency, slots and deadline), built by Sonnet
after the `image/jpg` alias change (ADR-0032) had merged, since both touch `OutsideResponses` and `ImageChecks`. The
review log at the end says what each lens changed.

## Why (runtime evidence from v0.3.0, 2026-12-16)

- Two house favourites (talkSPORT, talkSPORT 2) carry art at a Sonos image service on a public host. It answers
  `302 Found` with no body and `Location: https://<a public CDN>/<path>.jpg?t=<n>`. That CDN answers `200 image/jpeg`.
- `OutsideResponses` mapped every 3xx to `Refused(REDIRECT)`, so the favourites showed lettered tiles.
- Every other check passed on both hosts: DNS answer count, public addresses, path rules and TLS.

## Decision

An outside fetch may follow **at most one** redirect, and only when the redirect target would itself be accepted as
outside art under the same rules and the same setting, checked again from scratch. Nothing else in ADR-0032 changes,
and speaker art never follows a redirect.

1. **Which responses.** Only status codes 301, 302, 303, 307 and 308 with exactly one `Location` header are followed.
   Any other 3xx (300, 304 and 305 included), a missing `Location`, or two `Location` headers (even equal ones) is
   `Refused(REDIRECT)`, as before. The body of a 3xx is never read: the connection is closed as soon as the headers
   end, and the headers' existing bounds still apply. Header bytes of 0x80 and above are read as Latin-1, as for every
   header, and the outside rules refuse them.
2. **The target, checked raw first.** The raw `Location` is checked before any URI resolution (resolution normalises
   `../` away and mishandles a reference that is only a query): it is not empty, does not start with `?`, is at most
   2,400 characters (the 2,048-character path and query limit plus room for an authority), has only URI characters (so
   no space, tab, backslash, `#`, control character or non-ASCII byte, and no `%` without two hex digits), and its path
   part (before any `?`) has no dot segment and no `%2e`, `%2f` or `%5c`. `%2F` stays allowed in the query, which the
   Sonos image service needs.
3. **Resolution and the outside rules only.** The value is resolved against the URL of the request that was redirected
   (RFC 3986 section 5), so a relative reference means the same host. The result goes through `ArtRules.outside(String)`
   and nothing else, never `ArtRules.parse` or `ArtShape.parse`, whose speaker shapes point at the LAN. The rules are
   the guarded bean `ArtService` already holds (the one `OutsideArtGuard` has applied), never rules built from raw
   settings, so under `listed` the target host must be listed too and with outside art off nothing is followed. Every ADR-0032
   rule applies: `https` only, a strict authority (no user-info, no port but 443), the LDH host rules (no IP literal,
   `localhost` or `.local`), no fragment, and the path, query and length rules. Anything refused, and any exception
   raised while resolving (caught at the one site, its text going nowhere), is `Refused(REDIRECT)`. A path such as
   `/getaa?s=1` is only a path on the same public host.
4. **A fresh lookup and pin.** The target host is resolved again with the same lookup pool, the same answer limit (16)
   and the same address rules (public, off-host, off-link, pinned to the first allowed address), even when it is the
   same host: every hop's answers are judged again. The first connection's socket and address are never reused.
5. **Exactly one hop.** If the second response is any 3xx, the result is `Refused(REDIRECT)`. Otherwise it is judged
   exactly as a direct fetch is (`ImageChecks`, size limits, codings): an image, or no art.
6. **The hop is a re-entry; nothing is held across it.** `ArtFetches.loadOutside(target, deadline, hopsLeft)` runs the
   fetch with its slots as today. If the port answers `Moved`, the call leaves the slots with every per-host, outside
   and global permit returned, then checks the target and calls itself with `hopsLeft - 1`. The second hop therefore
   repeats today's order: a rate check (`hasToken`), the lookup (its pool permit released before any slot), the host's
   slot, an outside slot, a global slot, then the token is taken (`tryAcquire`) and the fetch made. A self-redirect, or
   two redirects that cross, cannot wait on each other. A busy target slot is 503 `busy`, never cached.
   `hopsLeft == 0` turns a `Moved` into `Refused(REDIRECT)`.
7. **Rate.** A followed fetch takes a second token from `OutsideRate`, checked before the second lookup. A redirect
   costs two of the 60 a minute, so a page of redirecting favourites cannot double the outside traffic unnoticed. With
   the bucket empty the result is 503 `busy` and no second lookup is made.
8. **One deadline, between hops.** Both hops run inside the single existing deadline, which is not extended or rebuilt:
   the same `Deadline` object goes to every lookup, slot wait and fetch, so every timeout in the second hop is no more
   than the time left. At the start of the second hop, a passed deadline is `TimedOut` (504 `device-timeout`) and an
   interrupted thread is `Interrupted` (503 `busy`) with its interrupt flag kept.
9. **The second request** is built exactly like the first: `GET`, `Host` for the target, the same `User-Agent`,
   `Accept`, `Accept-Encoding: identity` and `Connection: close`. No cookie, no `Referer`, nothing from the first
   request or response, so a token in the original query is never sent to the target.
10. **Caching and outcomes.** The answer is cached under the original art id and the original host
    (`(Host(original), art id)`), exactly as today: nothing is ever written under the target host's key, so two
    favourites that redirect to one target are cached independently, and the target URL is never stored or exposed.
    ADR-0032's outcomes are unchanged: a refused redirect is 404 `no-art`, cached 60 s.
11. **Logging.** One DEBUG line per logical fetch, written once the final result is known, with `elapsedMs` from the
    first hop's start and a `redirectFollowed` flag. A move never reaches the code that logs and maps results, and no
    `Location`, target host, path, query or address is ever logged.
12. **`listed` mode.** Under `listed` a redirect to a host that is not listed is refused, so a favourite whose art
    host redirects to a CDN needs that CDN in `sonos.art.outside-hosts` too (`docs/SETUP.md`).

## Code shape

- `device.Fetched` (new, sealed): `Done(ArtResult)` and `Moved(String location)`, whose `toString` is redacted.
  `OutsideArtSource.fetch` returns it, so a speaker's `ArtSource.fetch` (still an `ArtResult`) can never be followed.
  `ArtResult` and `ArtAnswers.settled`'s mapping are unchanged.
- `upnp.OutsideResponses` decides `Moved` only from the status set and exactly one `Location` header, and never reads
  the 3xx body. `OutsideArtFetcher` and `HttpsOutsideSource` pass it through.
- `device.ArtRedirects` (new): the raw checks and the resolution of 2 and 3, returning the absolute URL text, never
  throwing. `art.ArtFetches` applies `ArtRules.outside` to it, using the guarded rules passed from `ArtService` through
  `ArtLoads`. The art layer is where the slots, the rate and the waiter budget live, so the hop is decided there.

## Tests (deterministic: fake lookups, channel, ticker and latches; each shown to fail on revert)

- **Follow:** each of 301, 302, 303, 307 and 308 is a move; a 302 then a 200 image gives the image; a relative
  `Location` is looked up afresh on the same host and the lookups counted; a cross-host target is looked up afresh and
  connected by its own pinned address, under the same deadline object.
- **Refuse, with no second connection:** a `Location` that is `http`, has a port such as 8443, has user-info, is an IP
  literal (v4, v6, decimal or hex), is `localhost` or `x.local`, has a fragment, a dot segment or an encoded separator
  in its path, is over the length limits, is empty or query-only, has a backslash, tab or non-ASCII byte, is
  `//h:443@x`, `https:/x`, `https:x` or `%65vil.com`, or names a speaker (`http://<address>:1400/getaa?...`); a
  missing or duplicated `Location`; a 300, 304 or 305; a target that resolves to a private, own or on-link address;
  under `listed` a target that is not listed; a second 3xx after exactly two fetches; a deadline that passed or an
  interrupt between the hops (no second lookup, the flag kept); the rate empty before the second hop; a busy target
  slot; a name public at the first hop and private at the second (`ADDRESS`, no connection).
- **Slots and rate:** every permit and counter is back on every outcome (follow, refused target, lookup failures, slot
  busy, rate empty, second 3xx, timeout, exception); a self-redirect works with one slot per host and is busy with the
  host held by another fetch; two redirects that cross both finish; a fetch holding a host keeps its permit while
  another fetch redirects; the second lookup happens with nothing held and a slow one blocks nobody; two outside fetches
  in their second hop still leave a global slot for speaker art; exactly two tokens are spent.
- **Unchanged:** a 3xx body is never read; a speaker's 3xx is still refused; no log line holds a `Location`, a target
  host or an address, and a malformed `Location` leaves no text in the log.
- **Cache:** two favourites with different first hosts that redirect to one target are cached independently.

## Review log

- **Concurrency lens.** Replaced the first plan's swap of the per-host slot during the hop with a re-entry (C1), which
  holds nothing across the hop and cannot deadlock on a self-redirect or two crossing redirects. Put the hop in the art
  layer, which alone owns slots, rate and waiters, and made the port return a sealed type so `ArtResult` and the speaker
  path stay untouched (C2). Added the deadline and interrupt checks at the start of the second hop (C3), one log line
  per logical fetch (C4) and the permit, order, crossing and speaker-art tests (C5).
- **Security lens.** Limited the target check to `ArtRules.outside` so speaker shapes can never be reached (S1),
  kept `Moved` out of `ArtResult` and unlogged (S2), required the guarded rules bean (S3), added the raw checks before
  URI resolution (S4), counted `Location` strictly and named 305 (S5), caught every resolution exception at one site
  (S6), covered the second lookup by the re-entry (S7), reworded "the resolver is asked once" to once per hop (S8),
  keyed the cache by the original host only (S9) and told the owner that `listed` needs the target host listed (S10).
- **Build notes.** `/getaa?...` as a `Location` is a path on the same public host, not a speaker path: the test
  asserts it is fetched from that host and never from a speaker. The raw checks live in `device.ArtRedirects` (the
  `ArtShape` helpers they need are package-private) and the art layer applies `ArtRules.outside` to their result.
