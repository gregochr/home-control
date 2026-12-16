# ADR-0034: One checked redirect for outside art

## Status

Accepted, 2026-12-16, by the owner ("Yes, one checked hop"). It amends [ADR-0032](0032-art-from-outside-hosts.md),
which never followed a redirect. Built as step 8g (`docs/STEP-8G.md`, reviewed through a security and a concurrency
lens before the build).

## Context

ADR-0032 refused every 3xx from an outside host, because a redirect escapes every address rule: the next URL could name
any host, and the JDK client would resolve it unchecked. v0.3.0 showed the cost. Two house favourites (talkSPORT and
talkSPORT 2) carry art at a Sonos image service on a public host that answers `302 Found` with no body and a
`Location` on a public CDN, which answers `200 image/jpeg`. Every other check passed on both hosts, so the favourites
showed lettered tiles only because of the refusal.

## Decision

An outside fetch follows **at most one** redirect, and only to a target that passes every ADR-0032 rule again, from
scratch, under the same setting. Speaker art never follows a redirect.

- **Which responses.** 301, 302, 303, 307 and 308 with exactly one `Location`. Any other 3xx (300, 304 and 305
  included), no `Location` or two of them is refused as a redirect, as before. A 3xx's body is never read.
- **The target is checked before and after resolution.** The raw value must be non-empty, not query-only, at most 2,400
  characters, URI characters only, with no dot segment and no `%2e`, `%2f` or `%5c` in its path. It is then resolved
  against the URL that was redirected and judged by `ArtRules.outside` alone (never the speaker shapes), using the
  guarded rules `ArtService` holds. So `https` only, a strict authority, the host rules, no fragment, the path and
  length rules, and under `listed` the target host must be listed. Anything refused, and any exception while
  resolving, is a refused redirect, and no text of the value goes anywhere.
- **A fresh lookup and pin.** The target is resolved again, with the same answer limit and address rules, even when it
  is the same host. DNS is therefore asked once per hop, and every hop's answers are judged again. The JDK's positive
  DNS cache (about 30 s) usually serves the second lookup, so a rebinding resolver is no more likely to be asked twice.
- **A re-entry, not a swap.** The first fetch ends and returns every slot it held; the redirect is then followed as a
  new outside fetch with its own rate check, lookup, host slot, outside slot, global slot and token. Nothing is held
  across the hop, so a redirect to the same host or two that cross cannot deadlock, and a hop in flight never takes the
  slots speaker art needs. A busy target slot is 503 `busy`, never cached.
- **Rate.** A followed fetch spends two of the 60 tokens a minute; with one left it is 503 `busy` and the target is
  not looked up.
- **One deadline.** Both hops run under the one deadline, never extended. At the start of the second hop a passed
  deadline is 504 `device-timeout` and an interrupt is `busy` with the flag kept.
- **The type.** `device.Fetched` (`Done(ArtResult)` or `Moved(location)`, redacted `toString`) is what
  `OutsideArtSource.fetch` returns, so `ArtResult` and the speaker path are unchanged and a speaker's 3xx can never be
  followed. A second 3xx is `Refused(REDIRECT)`.
- **Cache and logs.** The answer is cached under the original host and art id, exactly as today; nothing is written
  under the target's key. One DEBUG line per logical fetch carries a `redirectFollowed` flag and never a `Location`,
  host, path or address.

## Options considered

- **One checked hop (chosen).** Shows the art of the hosts that redirect to a CDN, with every rule applied again;
  cost: a second lookup and token per redirect, and a little more code in the art layer.
- **Keep refusing redirects.** Safe and simple, but the two favourites stay lettered, and the owner chose to fix them.
- **Follow any number of redirects, or let the JDK client do it.** Every hop needs the same checks and a bound; the JDK
  resolves again unchecked, honours proxies and fetches certificate-named URLs. Refused.
- **Hold the first slots across the hop, swapping the per-host slot.** Fewer lookups under load, but a self-redirect or
  two crossing redirects can deadlock on each other's permits. Refused in review in favour of the re-entry.
- **Allow-list the CDN hosts.** Available as `listed`, which now needs the CDN listed too, but the owner chose `any`.

## Consequences

- Good: redirecting art hosts show their art; every check of ADR-0032 still holds for every hop.
- Bad: a fetch that is redirected costs two tokens and two lookups, and holds slots for two separate periods.
- Risk accepted: the redirect target's host learns that this home fetched this art (as the first host does). A token
  in the original query is never sent to the target: the second request has no cookie, `Referer` or carried header.
- Under `listed`, a favourite whose art host redirects to a CDN shows lettered tiles until the CDN is listed too
  (`docs/SETUP.md`).
- Stays refused: more than one redirect, a redirect to anything the outside rules refuse, redirects from speakers,
  proxies, non-images.

## Related

- `docs/STEP-8G.md` (the reviewed plan); [ADR-0032](0032-art-from-outside-hosts.md), [ADR-0030](0030-artwork-proxy.md),
  [ADR-0014](0014-lan-boundary-no-auth.md).
