# ADR-0032: Art from outside hosts

## Status

Accepted, 2026-12-13, by the owner, who decided that any public host is allowed, that the feature is on by default, and
that BouncyCastle may be used at test scope through the shared test PKI (`docs/STEP-8F.md`, "Owner decisions"); the
dependency-analysis ignore entries that last one needs were approved on 2026-12-15 (ADR-0026). It amends
[ADR-0030](0030-artwork-proxy.md). Built in two steps: 8f.1 (merged) is the client, with its rules, address checks,
limits and setting; 8f.2 wires it into room state, the catalogue and the art endpoints, with the port, the source key,
the slots, the rate, the outcomes and a start-up check. Amended by
[ADR-0034](0034-one-checked-redirect-for-outside-art.md) (2026-12-16): at most one redirect is followed, checked again
from scratch.

## Context

ADR-0030 let sonos-service fetch art only from a speaker, and left the real shape of speaker art to the owner's check
8e.3. That check (2026-12-13, on the house speakers; forms only, never a link) showed:

- **Favourites:** of 9, 6 carry an `albumArtURI`, and every one is an absolute `https` URL on an outside host on port
  443. None is a `/getaa?` path.
- **Rooms:** all three play a radio favourite, so their art is the favourites' outside art and was reported as null.
- **Hosts:** three public CDNs or image services. One takes the source image as a query parameter whose value holds
  `%2F`; no path holds `%2F`, `%2E`, `%5C` or a dot segment.
- **Through the speaker:** a speaker's `/getaa?s=1&u=<https URL>` answers 404 for all three, so a speaker will not
  fetch `https` art for the service.
- **Fetched directly:** each answers 200 with a real JPEG or PNG of 15 to 27 KB, matching its `Content-Type`.

So every image the owner would see is on an outside host, and the only way to show it is for the service to fetch it.

## Decision

A third, separate kind of target, under its own rules. Nothing the speaker rules guard is loosened.

- **Separate types.** `OutsideHost`, `OutsidePath` and `OutsideTarget` are validated in their constructors, and
  `ArtPath` keeps the `/getaa?` rule for speaker paths. `ArtRules`, built from settings, decides whether a reference is
  outside art, so with the feature off, or a host not allowed, the reference gets a null id, never an id that then
  answers 404. `ArtShape.Target` is `Relative`, `Absolute` or `Outside(OutsideTarget)`, and callers switch on the
  variant. `ArtRules.parse` (the speaker rules first, then the outside rules under the setting) replaces
  `ArtShape.parse` in the three places that decide whether a reference has art: `StateProjector.artRef` (rooms), the
  catalogue's favourites (`CatalogueBuilder`) and `ArtService`, so state, the catalogue and the endpoints agree. The
  rules ride on `ArtIds`, which state and the catalogue already receive. An id issued before a setting changed answers
  404 `no-art` (the endpoint applies the rules again), never a fetch.
- **What is outside art.** An `https` URL (case-insensitive) with a strict authority (a host, no user-info, no port or
  exactly `:443`), no fragment; a host of ASCII LDH labels (1 to 63 bytes each, at least two labels, at most 253 bytes,
  lower-cased, no trailing dot, the last label alphabetic or `xn--`), which refuses every numeric form and `localhost`,
  `.localhost`, `.local`, `.home.arpa`, `.internal` and `.ts.net` (hygiene, not a control); a path with no dot segment
  and no encoded `.`, `/` or `\`, at most 2,048 characters with its query. `%2F` is allowed in the query only.
- **Where it may connect: public, off-host, off-link, pinned.**
  - The name is resolved as `host.` (fully qualified, so no search domain is appended; the name still goes to the
    system resolver, which may be a LAN or tailnet one).
    No answer, more than 16 answers, or any one address that is not allowed refuses the whole name.
  - IPv4 is allowed unless it is in `0/8`, `10/8`, `100.64/10`, `127/8`, `169.254/16`, `172.16/12`, `192.168/16`,
    `192.0.0/24`, `192.0.2/24`, `192.88.99/24`, `198.18/15`, `198.51.100/24`, `203.0.113/24`, `224/4` or `240/4`.
    IPv6 is allowed only inside `2000::/3`, minus `2001::/23`, `2001:db8::/32`, `2002::/16`, `3fff::/20` and
    `5f00::/16`; the JDK usually returns `::ffff:` answers as IPv4, so the IPv4 rules judge them, and one that comes back
    as an IPv6 address with mapped bytes is outside `2000::/3` and refused.
  - SonarCloud's java:S1313 (hard-coded IP address) flags the ranges in `PublicAddresses`. They are marked false
    positive in SonarCloud, not rewritten (owner, 2026-12-15): the rule guards against code that hard-codes a server
    to connect to, and these are fixed IANA special-purpose ranges the client must never reach. Written as CIDR text
    they can be checked line by line against the IANA registries when ranges are added; numbers or a separate file
    would only hide them from review. The list changes only through a reviewed release, never through configuration.
  - Never the host's own addresses or any on-link prefix of its interfaces, IPv4 and IPv6: with ISP IPv6 the server,
    router, speakers and NAS all have global addresses, and without this rule a hostile name could make the service
    open TCP/443 into the LAN. A global IPv6 address (not link-local, not unique-local) is refused at no more than its
    /48, whatever prefix the interface reports, because a DHCPv6 address on a /128 has no on-link prefix and its
    neighbours would otherwise be allowed. If the interfaces cannot be read, everything is refused.
  - The connection goes to the first allowed address (IPv4 first), by address, and the name is never resolved again
    for that request (so a rebinding resolver is asked once per hop, and every hop's answers are judged again;
    ADR-0034).
- **TLS.** `new Socket(Proxy.NO_PROXY)`, so no SOCKS or proxy property is consulted; TLS layered on it with
  `createSocket(socket, host, 443, true)`; the `SSLContext` is injected and built from the JDK's default trust store
  (no custom trust manager or hostname verifier); `endpointIdentificationAlgorithm` set to `HTTPS` by hand (it is off by
  default on a layered socket); TLS 1.3 and 1.2; the handshake before anything is written. A certificate for another
  name is no art. **Revocation is not checked**, and the trust store is as fresh as the base image;
  `com.sun.security.enableAIAcaIssuers`, `ocsp.enable`, `com.sun.security.enableCRLDP` and
  `com.sun.net.ssl.checkRevocation` stay off, because the JDK
  would otherwise fetch `http` URLs named in an attacker's certificate, unpinned. A test asserts it.
- **The port.** `device.OutsideArtSource` (implemented by `upnp.HttpsOutsideSource`, the only code the `art` layer
  reaches outside hosts through) has two steps, `resolve` and `fetch`, so the layer can look the name up before it takes
  a fetch slot. A lookup that fails is an `ArtResult` (refused address, busy, timed out, interrupted), mapped like any
  other result.
- **A bounded HTTP/1.1 client** (`OutsideArtFetcher`, `OutsideResponses`). One task for connect, handshake, request and
  response, waited on with `future.get(remaining)`; at the deadline every socket is closed, and each read's timeout is
  capped at the time left, never 0, so a host that sends a byte at a time cannot hold a slot. The request is `GET`,
  `Host`, `User-Agent: home-control`, `Accept`, `Accept-Encoding: identity` and `Connection: close`, nothing else. The
  answer has hard bounds (a 1 KiB status line, 64 header lines of at most 8 KiB and 32 KiB in all, at most 4 interim
  responses); a 3xx is followed at most once and only as ADR-0034 says; folded headers, a length with a transfer
  coding, duplicate or overflowing lengths, any coding but `chunked` and `identity`, a body over 1 MiB, and a body or chunked stream cut short are all
  refused or errors, never art. The image check is the speaker fetch's own (`ImageChecks`), shared, never decoded.
- **Never logged:** the host, the path, the query, any address, any header value, the certificate, or the message of
  any exception. Failures are `ArtResult` values only.
- **Lookups, slots, rate, keys.**
  - Lookups run on a dedicated pool of 4 threads with at most 4 outstanding: a fifth answers busy, and the wait is
    bounded by the deadline. An abandoned lookup keeps its thread until the resolver gives up and releases its own
    permit in a `finally`, so a resolver that never answers cannot starve speaker art, and resolution happens before a
    global fetch slot is taken.
  - After resolution an outside fetch takes 1 slot per host (`SourceSlots`, whose map drops an entry when its last
    permit returns), then one of **2 outside slots** (`FetchSlots.OUTSIDE_SLOTS`, taken only for a `Host` key), then
    one of the 4 global fetch slots, all within the shared waiter budget and released in `finally`. So outside fetches
    hold at most 2 of the 4 global slots and speaker art always has at least 2, however slow the outside hosts are
    (reviewers showed that without the cap, 4 slow hosts and a reloading page could keep speaker art at 503 for a
    large share of the time, indefinitely).
  - At most 60 outside fetches a minute across the service (`OutsideRate`, a token bucket on the monotonic clock);
    beyond that is busy. The bucket is checked without taking a token (`hasToken`) **before** the lookup, so once it
    is empty a request costs no DNS query and waits for no slot (an attacker-chosen name's DNS sees nothing); the
    token is taken after the slots, just before the fetch, so a request that gets no slot wastes none.
  - The cache key and the slot map take a sealed `ArtSourceKey`, `Player(PlayerId)` or `Host(OutsideHost)`, never a
    sentinel `PlayerId` that a LAN device could claim.
  - Outside art never checks a speaker: a room whose coordinator is offline, or a favourite when no speaker is online,
    still gets it.
- **The switch.** `sonos.art.outside: any | listed | off`, default `any`; `off` gives no art for outside references,
  exactly as before. `sonos.art.outside-hosts` lists exact host names, used only when `outside` is `listed`: each is
  validated by the host rules at start-up and a bad one stops start-up (without naming it), matching is exact and never
  by suffix, and an empty list with `listed` means no outside art, never any.
- **Start-up check.** If a JDK setting would let a certificate make the service fetch a URL
  (`OutsideTlsChannel.certificateFetchesAreOff()` is false), outside art is turned off for that run, with one WARN that
  names no host. The configured setting is not changed; the check is `OutsideArtGuard`, applied where the settings
  bean is made, so every consumer sees the same rules.
- **Outcomes**: host not allowed or switched off, no DNS answer, too many answers, a refused address, a refused 3xx, a
  4xx, a bad header, too large, a non-image: 404 `no-art`, cached 60 s. Connect failure, TLS failure, wrong
  certificate, a 5xx, a truncated body: 502 `device-error`, 10 s. Deadline: 504 `device-timeout`, 10 s. Lookup pool full or rate
  reached: 503 `busy`, never cached.
- **`image/jpg` is an alias of JPEG** (2026-12-16; found on v0.3.0, where Classic FM's CloudFront-hosted art was
  refused as `content-type`). A host's `Content-Type` is read by `ImageType.fromClaimedContentType`, which takes
  `image/jpeg`, `image/png` and `image/jpg`, with the same case and parameter rules and no prefix or substring match
  (`image/pjpeg`, `image/jpe` and `image/webp` stay refused). The magic bytes still decide: `image/jpg` over a PNG or
  garbage is refused as `content`, and the service always sends `image/jpeg` on. The alias covers both the outside and
  the speaker fetch, which share `ImageChecks`. `ImageType.fromContentType` stays strict, so admin-app's relay of a
  service's answer still refuses `image/jpg`. Each fetch's DEBUG line carries the refusal reason and the source kind
  (`speaker` or `outside`), never a host or path.

## Options considered

- **The service fetches outside art under these rules (chosen).** The only way to show the art; cost: an internet
  fetcher driven by LAN data, bounded by the rules above and their tests.
- **Ask the speaker to fetch it.** Refused by the speakers for `https` (404), so it cannot work.
- **Give clients the art URL.** Breaks ADR-0014 and points browsers at outside hosts.
- **Allow-list hosts only.** Available as `listed`, but the owner chose `any` so the Favourites page need not show art
  hosts.
- **Follow redirects, or use the JDK client.** The JDK client would resolve the name again, take a proxy from
  properties, and fetch certificate-named URLs; redirects would escape every address rule. Unlimited or unchecked
  following stays refused; **one redirect, checked again from scratch, is followed since ADR-0034** (2026-12-16).

## Consequences

- Good: favourites and playing rooms show their art.
- Bad: an internet fetcher exists. A device posing as a speaker, or any favourite, can make the service GET a public
  `https` URL; it gets back only an image or no art, at most 4 at once and 60 a minute, cached.
- Risk accepted: **privacy**. The art hosts learn that this home fetched this art, as they do when the speakers or the
  app fetch it. A favourite's URL can carry a token (the Sonos image service takes a `partnerId`); it never leaves the
  service and is never logged (ADR-0014).
- Risk accepted: **revocation is not checked**; a revoked but unexpired certificate for an art host would be accepted.
- Allowed, knowingly: a name that resolves to the home's own public IPv4 (hairpin NAT) or to the router's WAN IPv6.
  The TLS host-name check means nothing is requested unless that device serves a publicly trusted certificate for the
  name.
- Stays refused: private, own, on-link and tailnet addresses; `http` to the internet; IP literals; more than one
  redirect, and any redirect to a target the outside rules refuse (ADR-0034); proxies; non-images.
- Switch off with `sonos.art.outside: off` and a restart: the lettered tiles come back.
- Test certificates come from `TestPki` in platform-core's test fixtures (BouncyCastle at test scope); hue-service and
  sonos-service name two ignore entries for it in the dependency analysis (ADR-0026).
- Test addresses: tests name addresses outside the documentation ranges with `Ip.v4(...)` and `Ip.v6Groups(...)`
  (numbers, never a dotted literal). **Owner decision 2026-12-15:** the fixture scanner (`SonosFixtureScanner`) accepts
  exactly five more URL host spellings in test sources (not in fixture files): `localhost`, `printer.local`, `[::1]`,
  `2130706433` and `0x7f.0x1`, an explicit named list, because the refusal tests for outside art must name the forms an
  attacker would use. Near misses are still found.

## Note, 2026-12-23: the radio relay

The radio relay (ADR-0037) is a second fetcher of outside content. It uses these address rules and pins the address it
checked, for addresses learned from a speaker only. With a JDK setting that lets a certificate cause a fetch switched
on, the relay stays off with one warning, as outside art does.

## Related

- `docs/STEP-8F.md` (the reviewed plan); [ADR-0030](0030-artwork-proxy.md), [ADR-0014](0014-lan-boundary-no-auth.md),
  [ADR-0026](0026-architecture-checks-fail-the-build.md).
