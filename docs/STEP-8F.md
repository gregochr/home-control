# Step 8f: art from outside hosts

Plan v2, 2026-12-13. The owner asked for it after check 8e.3 showed that no art appears anywhere. v1 was reviewed
through an SSRF and network-security lens and a correctness, codebase-fit and testability lens; every must-fix and
should-fix is folded in and listed in the review log at the end. The owner's decisions are at the end.

## Why

ADR-0030 lets sonos-service fetch art only from a speaker: a `/getaa?` path, or an `http` URL whose host is a current
player's address. It refused "fetch art from any host the metadata names" and left the real shape of speaker art to
check 8e.3. That check (2026-12-13, on the house speakers; only forms were printed, never a link):

- **Favourites:** 9 in all. 6 carry an `albumArtURI`, and every one is an absolute `https` URL on an outside host,
  port 443. The other 3 carry none. None is a `/getaa?` path.
- **Rooms:** all three play a radio favourite. Their reported `art` is null, because the art they play is the
  favourites' outside art.
- **Hosts:** three public CDNs or image services: a CloudFront distribution, a BBC static-files host, and Sonos's own
  image service. That last one takes the source image as a query parameter whose value contains `%2F`; no path
  contains `%2F`, `%2E`, `%5C` or a dot segment.
- **Through the speaker:** a speaker's `/getaa?s=1&u=<https URL>` answers 404 for all three, so a speaker will not
  fetch `https` art on the service's behalf.
- **Fetched directly:** each answers 200 with a real JPEG or PNG of 15–27 KB, matching its `Content-Type`, well inside
  the existing caps.

So every image the owner would see is on an outside host, and the only way to show it is for the service to fetch it.
This plan adds that fetch as a third, separate kind of target under its own rules, and loosens nothing the speaker
rules guard.

## What changes

### 1. Types: a third target, kept apart

- **New types in `device`:** `OutsideHost` and `OutsidePath`, each validated in its constructor. `ArtPath` is
  unchanged and keeps the `/getaa?` rule for speaker paths.
- **`ArtShape.Target`** becomes `Relative(ArtPath)`, `Absolute(authority, ArtPath)` and `Outside(OutsideHost,
  OutsidePath)`. `path()` leaves the sealed interface; callers switch on the variant.
- **The rules become an object.** `ArtRules`, built from settings, replaces the static `ArtShape.parse` in all three
  places that decide whether a reference has art: `StateProjector.artRef` (rooms, and `ArtViews` through it),
  `CatalogueBuilder.fetchableArt` (favourites) and `ArtService`. So with outside art switched off, or a host not
  allowed, the reference gets a **null id**, exactly as today, never an id that then answers 404.

A reference is an `Outside` target only if all of the following hold; otherwise it is no art:

- **The authority** is parsed with a strict pattern on the raw text, not with `URI.getHost()` and `getPort()`: no
  user-info, a host, and either no port or exactly `:443`.
- **Scheme:** `https` exactly, case-insensitive. `http` stays speaker-only.
- **Host:**
  - ASCII LDH labels only (letters, digits, hyphen; no leading or trailing hyphen), each 1–63 bytes, at least two
    labels, at most 253 bytes, lower-cased;
  - no trailing dot (one is refused, not stripped);
  - the last label alphabetic, or `xn--` followed by LDH. That refuses every numeric form, such as `2130706433` and
    `0x7f.0x1`, before resolution;
  - not `localhost`, and not under `.localhost`, `.local`, `.home.arpa`, `.internal` or `.ts.net`. This short list is
    hygiene, not a control: it keeps `.local` away from mDNS, and the tailnet's names away from MagicDNS. The address
    rules are the control.
- **No fragment.**
- **Path:**
  - it starts with `/`; an empty path is sent as `/`;
  - URI characters only (no space, control character, backslash, `#` or `"`);
  - no dot segment, and no encoded `.`, `/` or `\`;
  - path and query together at most 2,048 characters.
- **Query:** optional. URI characters only, `%` followed by two hex digits. The dot-segment and encoded-separator
  rules don't apply to the query, because the Sonos image service needs `%2F` there. These rules are enough to make
  the request line safe: no CR, LF, space or other separator can reach it.

The art id stays the keyed HMAC of the whole reference (ADR-0030), so no host or path leaves the service.

### 2. Where it may connect: public, off-host, off-link, pinned

- **Resolve** `host + "."` (a fully qualified name, so the resolver never appends `resolv.conf` search domains and
  never leaks an attacker's name to MagicDNS or the LAN resolver). No answer, or more than 16 addresses, is no art.
- **Every** returned address must be allowed. If any one is not, the whole name is refused, never filtered down to the
  good ones.
- **IPv4** is allowed unless it is in:
  - `0/8`, `10/8`, `100.64/10` (CGNAT and the tailnet), `127/8`, `169.254/16`, `172.16/12`, `192.168/16`;
  - `192.0.0/24`, `192.0.2/24`, `192.88.99/24`, `198.18/15`, `198.51.100/24`, `203.0.113/24`;
  - `224/4`, `240/4` (which includes the limited broadcast address).
- **IPv6** is allowed only inside `2000::/3`, and then refused if it is in `2001::/23`, `2001:db8::/32`, `2002::/16`
  (6to4), `3fff::/20` or `5f00::/16`. Everything outside `2000::/3` is refused, which covers loopback, unspecified,
  link-local, site-local, ULA, multicast, discard, and the NAT64, mapped and compatible forms, whatever IPv4 they
  carry. The JDK returns a `::ffff:` answer as an `Inet4Address`, so the IPv4 rules judge it.
- **Never the host itself or its links.** Behind a seam, also refused:
  - every address of the host's own interfaces (`OwnAddresses`);
  - every on-link prefix of every interface, IPv4 and IPv6.

  With ISP IPv6, the server, the router, the speakers and the NAS all have global addresses. Without this rule a
  hostile name could make the service open TCP/443 into the LAN.
- **Pin:**
  - the connection goes to the first allowed address, IPv4 first, by address, with the existing connect timeout, and
    the name is never resolved again for this fetch;
  - the socket is `new Socket(Proxy.NO_PROXY)`, so no SOCKS or proxy property is consulted;
  - TLS is layered on it with `createSocket(socket, host, 443, true)`.
- **TLS:**
  - the `SSLContext` is a constructor argument. Production builds it explicitly from the JDK's default trust store
    (`TrustManagerFactory` initialised with a null `KeyStore`), never a custom trust manager or hostname verifier;
  - on the layered socket, `endpointIdentificationAlgorithm` is set to `HTTPS` (it is off by default there) and the
    protocols to TLSv1.3 and TLSv1.2, then `startHandshake()` is called before anything is written;
  - a certificate that doesn't match the host is no art.
- **No revocation checking, and no certificate-driven fetches.** The JDK would fetch `http` URLs named in an
  attacker's certificate, unpinned. So `com.sun.security.enableAIAcaIssuers`, `ocsp.enable`,
  `com.sun.security.enableCRLDP` and `com.sun.net.ssl.checkRevocation` stay off, and a test asserts it. The ADR says revocation isn't checked, and that the
  trust store is as fresh as the base image.

`PublicAddresses` (the ranges) and the own-and-on-link check are pure, separately tested classes. The resolver and
the interface list are seams, so tests never touch DNS or real interfaces.

### 3. The exchange: a bounded HTTP/1.1 client

`OutsideArtFetcher`, in the `upnp` package beside the unchanged `ArtFetcher`:

- **One deadline over the whole exchange.** The connect, handshake, request and response run as one task, waited on
  with `future.get(remaining)`, as `DeadlineExchange` does. At the deadline the socket is closed, which ends any
  blocked read. Each read's timeout is also capped at the time left, never 0. So a server that sends a byte at a time
  can't hold a slot past the deadline.
- **Request:** `GET <path>[?<query>] HTTP/1.1`, `Host: <host>`, `User-Agent: home-control`, `Accept: image/jpeg,
  image/png`, `Accept-Encoding: identity`, `Connection: close`. Nothing else: no cookies, no `Referer`, no
  credentials.
- **Response, with hard bounds:**
  - the status line at most 1 KiB; at most 64 header lines of at most 8 KiB each, 32 KiB in all;
  - 1xx interim responses (103 Early Hints) are skipped, up to 4;
  - then 200 only. Any 3xx is no art (redirects are never followed), and other statuses are mapped in section 4;
  - folded header lines are refused (no art);
  - `Content-Length` together with `Transfer-Encoding`, duplicate or conflicting `Content-Length`, or a length that
    overflows, is no art;
  - `Transfer-Encoding` other than absent or exactly `chunked` is no art. Chunk sizes are bounded, and a chunked body
    must end with its final chunk;
  - `Content-Encoding` other than absent or `identity` is no art;
  - the body is at most 1 MiB, declared or read. Over that is too large, never a truncated image;
  - a body shorter than its `Content-Length`, or a connection closed mid-chunk, is an error, never cached as art.
- **The image check is the speaker fetch's own** `ImageType` check, shared, not copied: JPEG or PNG on the bytes,
  `Content-Type` matching, dimensions bounded, never decoded.
- **What is never logged:** the host, the path, the query, any address, any header value, the certificate, or the
  message of any exception. JDK messages carry the host name and the certificate's names. Exceptions are logged by
  class only, as now.

### 4. Lookups, slots, keys, outcomes

- **Lookups:** a dedicated executor of 4 threads with no queue, so a fifth lookup is rejected and answers
  `ArtResult.Busy` (503 `busy`).
  - Resolution happens **before** a global fetch slot is taken, so a resolver that never answers can't starve speaker
    art.
  - The fetch waits at most until its deadline; an abandoned lookup keeps its thread until the resolver gives up.
  - Every throwable is caught inside the lookup task (nothing reaches stderr), and its permit is released in the
    task's own `finally`.
- **Slots:** after resolution, an outside fetch takes 1 slot per host, then one of **2 outside slots**, then one of
  the 4 global fetch slots, with the waiter budget it shares with speaker fetches. The per-host map drops an entry
  when its last permit returns, so attacker-chosen names can't grow it. Outside fetches therefore hold at most 2 of
  the 4 global slots and speaker art always has at least 2 (the earlier "accepted: 4 slow outside fetches hold speaker
  art off for about 3 s" is withdrawn: repeated page loads would have made it near-permanent).
- **Rate:** at most 60 outside fetches a minute across the service (a token bucket on the monotonic clock). Beyond
  that answers 503 `busy`, so the service can't be used to hammer a host. Checked (not taken) before the lookup, so
  an empty bucket costs no DNS query; taken after the slots, just before the fetch.
- **Keys:** the cache key and the slot map take a sealed `ArtSourceKey`, either `Player(PlayerId)` or
  `Host(OutsideHost)`. It is never a sentinel `PlayerId` that a LAN device could claim.
- **Offline rules:** `ArtPolicy` gains an Outside choice that never checks a speaker. A room whose coordinator is
  offline, or a favourite when no speaker is online, still gets outside art. `docs/API.md` says so.
- **Outcomes,** with new `ArtRefusal` reasons and `ArtResult.Busy`, and neutral problem wording ("the art source", not
  "the speaker"):

  | Cause | Answer | Cached |
  |---|---|---|
  | Host not allowed, or switched off (only if the id was issued before a config change) | 404 `no-art` | 60 s |
  | No DNS answer, too many answers, a refused address | 404 `no-art` | 60 s |
  | Connect refused or unreachable, TLS failure, wrong certificate | 502 `device-error` | 10 s |
  | A 3xx, 4xx, a bad header, too large, a non-image | 404 `no-art` | 60 s |
  | A 5xx, a truncated body | 502 `device-error` | 10 s |
  | Deadline reached | 504 `device-timeout` | 10 s |
  | Lookup executor full, or the rate reached | 503 `busy` | never |

### 5. Config

A nested `Art` record under `sonos`, bound with `@DefaultValue`:

- `sonos.art.outside: any | listed | off`, default `any` (owner decisions 1 and 2). `off` gives no art for outside references, exactly
  as today.
- `sonos.art.outside-hosts: []`: exact host names, used only when `outside` is `listed`.
  - Each entry is validated at start-up, by the host rules in section 1, and start-up fails on a bad one.
  - Matching is exact, never by suffix: a shared-tenant suffix such as a CDN's means nothing.
  - An empty list with `listed` means no outside art, never "any". This mode is explicit, so a mistyped list fails
    closed.
- Hosts are never logged, and no page shows them.

### 6. ADR-0032 and amendments

**ADR-0032, "Art from outside hosts"** records:

- the 8e.3 evidence, and that speakers won't fetch `https`;
- the separate types and the rules object;
- the address rules: public, off-host, off-link and pinned;
- the TLS settings, with no revocation checking;
- the bounded client and its deadline;
- the lookup bound, the rate and the keys;
- the switch;
- the risks below.

**Amendments elsewhere:**

- **ADR-0030:** a dated amendment pointing to ADR-0032. Its status line changes; the "never connects outside the LAN
  itself" and "art on outside hosts is never shown" sentences are struck; and risk (b) is decided: a `/getaa?u=` with
  an `http` URL stays as accepted, while `https` is moot because speakers return 404.
- **STEP-8:** owner decision 3 gets a dated note.
- **AGENTS.md:** the artwork-proxy deliberate decisions.

### Risks, named

- **An internet fetcher driven by LAN data.** A device posing as a speaker, or any favourite, can make the service
  GET a public `https` URL. It gets back only an image or no art, at most 4 at once and 60 a minute, cached.
- **Privacy:** the art hosts learn that this home fetched this art, as they do when the speakers or the app fetch
  it. A favourite's URL can carry a token (the Sonos image service takes a `partnerId`); it never leaves the service
  and is never logged (ADR-0014).
- **Revocation isn't checked;** a revoked but unexpired certificate for an art host would be accepted.
- **What is refused stays refused:**
  - no private, own, on-link or tailnet address;
  - no `http` to the internet;
  - no IP literal;
  - no redirect;
  - no proxy;
  - no non-image.

## Tests

None touches the real network or DNS.

**The test PKI (owner decision 3):** hue-service already generates certificates at run time in `TestPki` and `FakeTls`, with
BouncyCastle at test scope, managed in the root pom. They move into platform-core's test-fixtures jar, so sonos-service
uses them without copying, since a copy would fail Sonar's duplication gate. hue-service's tests switch to the shared
fixtures, and `LogCapture`/`LogLeaks` move there too, so sonos-service can prove no leaks.

- **`ArtShapeTest` / `ArtRulesTest`:**
  - every accepted and refused authority, host and path form, with the at-limit cases (a 63-byte label, a 253-byte
    name, `:443` written out, 2,048 characters);
  - every numeric host form, a trailing dot, and each local-only suffix;
  - `%2F` accepted in the query and refused in the path;
  - an empty path sent as `/`;
  - `http` with a name stays no art;
  - the switch and the `listed` mode giving a null id in state and the catalogue (via `StateProjector` and
    `CatalogueBuilder`);
  - existing speaker cases unchanged.
- **`PublicAddressesTest`:** every IPv4 range at its first and last address and one either side; `2000::/3`'s edges;
  each subtracted IPv6 range; NAT64, 6to4, Teredo, mapped and compatible forms refused; a `::ffff:` answer judged as
  IPv4.
- **`LocalAddressesTest`:** own addresses and on-link prefixes, IPv4 and IPv6, from a fake interface list. One bad
  address among good ones refuses the name.
- **`OutsideArtFetcherTest`,** against a local TLS server with certificates from the shared test PKI and an
  `SSLContext` trusting its test CA; the address policy is a parameter here only. It follows `ArtFetcherTest`'s
  pattern (the system ticker, a short deadline, a server held on a latch), so timing is deterministic:
  - a JPEG and a PNG; the exact request bytes; SNI sent;
  - a certificate **trusted but issued for another name** (the only test that catches a forgotten
    `endpointIdentificationAlgorithm`); an untrusted certificate;
  - `Proxy.NO_PROXY`: a SOCKS property set in the test is not used;
  - a 103 then a 200; a 301 and a 302 not followed; a 404 and a 503;
  - every header bound at and over its limit; a folded header; CL with TE; duplicate CL; an overflowing CL;
  - chunked: an oversized chunk size, and no final chunk;
  - a body over 1 MiB, with and without a length; a body shorter than its length;
  - gzip; a non-image; a mismatched type;
  - a server that **trickles** the handshake, and one that trickles the body, both cut at the deadline;
  - no leaks for unknown host, wrong certificate and connection refused (`LogCapture`, `LogLeaks`, and stderr
    captured).
- **Production wiring:** a test proves that the production bean uses the public-only, off-host, off-link policy, the
  default trust store and the revocation properties off, so no test seam can reach production.
- **Lookups:** a resolver that never answers is abandoned at the deadline and its permit is released when it
  finally returns; the fifth outstanding lookup answers `busy`; speaker art still works while all 4 lookups hang; a
  rebinding resolver is asked once; more than 16 addresses is no art; the resolver is asked for `host.`.
- **`ArtService`, `ArtFetches`, `ArtCache`, `ArtPolicy`:**
  - favourite and room art from an outside host;
  - outside art with the coordinator offline;
  - 1 per host, and the per-host map emptied;
  - shared global slots; the rate limit;
  - the `ArtSourceKey` keying;
  - each row of the outcome table;
  - the problem JSON and headers as now.
- **Admin app:** unchanged. Its art pact already covers an image; constructor changes only.
- **Gates,** in order: the full root `./mvnw clean verify`; stability loops (4 × 5) on the fetcher, lookup and service
  tests; PIT last, on the `sonos-service` shards that hold `upnp`, `device` and `art`, killing every survivor that
  points at untested behaviour.

## Delivery

Two PRs, after the mDNS PR merges (it changes `SonosProperties`, `SonosSettings`, `WholeApplicationTest` and the same
docs, and ADR-0031 must land first). Each is built by a Sonnet builder, with two security lenses on the diff before it
opens.

1. **8f.1, the client, unwired:**
   - the test PKI and log fixtures move to platform-core's test-fixtures jar;
   - `OutsideArtFetcher`, `PublicAddresses`, the own-and-on-link check and the lookup executor, in `upnp`, with their
     tests.
   - **Before building, a SpotBugs spike:** if FindSecBugs flags `new Socket` (`UNENCRYPTED_SOCKET`) or the TLS
     layering, the builder stops and the planning session takes it to the owner. Suppressions are never added.
2. **8f.2, wiring it in:**
   - the types, `ArtRules` and the three call sites;
   - the port in `device`, the source key, the policy, the slots and the rate;
   - the outcomes; config; `ArtBeans`;
   - **at start-up, outside art is turned off** (logged once, naming no host) when
     `OutsideTlsChannel.certificateFetchesAreOff()` is false, with a test;
   - ADR-0032, and every doc in section 6 plus `docs/API.md`'s art sections, `docs/PLAN.md` §5.1 and
     `config.example.yaml`.

*Built as planned, with these choices (8f.2):* the rules ride on `ArtIds`; `ArtPolicy.Chosen` carries its `ArtPath`
and a `Hosted` choice carries the `OutsideTarget`; `FetchSlots` (the global and per-source slots) and `ArtLoads` (the
policy, cache and fetches) are split out of `ArtFetches` and `ArtService` for the fan-out limit; per-source slots wait
up to the slot budget, like the speaker slots did; the rate token is taken after the slots, so a refused fetch holds
none, and checked first without taking, so an empty bucket makes no lookup; outside fetches share 2 outside slots; `Target.Outside` holds the `OutsideTarget` that 8f.1 built.

**Then, with the owner, after the release:**

- the Favourites page shows art for the 6 favourites that have it;
- a playing room shows it on the Devices page;
- the Stream Deck is unaffected;
- `sonos.art.outside: off` and a restart bring back the lettered tiles.

## Owner decisions (2026-12-13)

1. **Any public host**, under every rule above (`sonos.art.outside: any`). `listed` stays available, so the Favourites
   page doesn't need to show art hosts.
2. **On by default.** `sonos.art.outside` defaults to `any`.
3. **BouncyCastle at test scope is approved** for sonos-service's tests, through hue-service's certificate generator
   moved into platform-core's test fixtures.

## Review log

v1 → v2, from an SSRF and network-security lens and a correctness, codebase-fit and testability lens (2026-12-13):

- **Must-fix:**
  - LAN devices' global IPv6 addresses passed → own addresses and on-link prefixes refused (2);
  - a socket timeout doesn't bound the exchange → one task with `future.get(remaining)`, the socket closed at the
    deadline, trickle tests (3);
  - the switch only stopped the fetch, not the id → `ArtRules` in all three call sites (1, 5);
  - `ArtPath` can't hold an outside path → separate types, a restructured `Target` (1);
  - the path rules refused the Sonos image service's `%2F` query → separator rules on the path only (1);
  - no port or packages named → `device` port, `upnp` implementation, `ArtBeans` (Delivery);
  - the test CA and its injection → an injected `SSLContext` and the shared test PKI (2, Tests, owner decision 3).
- **Should-fix:**
  - IPv6 as an allowlist, with the embedded forms refused, and `192.88.99/24` added (2);
  - certificate-driven fetches off, with a test (2);
  - `Proxy.NO_PROXY` (2);
  - endpoint identification set by hand on the layered socket, with a wrong-name test (2, Tests);
  - JDK exception messages never logged, and stderr captured (3, 4);
  - resolution before a global slot, and the permit released in `finally` (4);
  - the per-host map pruned (4);
  - the sealed source key (4);
  - `outside-hosts` failing closed and matched exactly (5);
  - the offline rules for outside art (4);
  - `ArtResult.Busy` and the outcome table (4);
  - the parser gaps: truncation, CL/TE, folded headers, the empty path, the shared image check (3);
  - the production wiring test (Tests);
  - the trailing dot (1);
  - the missed docs (6, Delivery);
  - a split into two PRs, with the PIT shards named (Delivery, Tests);
  - a SpotBugs spike (Delivery).
- **Nits, folded in:**
  - resolving `host.` (2);
  - the last label alphabetic (1);
  - the strict authority pattern (1);
  - the local-only list described as hygiene (1);
  - a global rate (4);
  - "counted by reason" dropped (3);
  - the slow-outside-fetch risk named (4);
  - revocation not checked, named (2, Risks);
  - the room art forms stated as derived from the favourites they play (Why);
  - the mDNS conflicts named (Delivery).
