# ADR-0014: No authentication beyond the LAN and Tailscale boundary

## Status

Accepted, 2026-12-05, by the owner (`CLAUDE.md`, "Out of scope for v1": "auth beyond the LAN/Tailscale boundary";
`AGENTS.md`, "Deliberate decisions"). The Origin rejection and "no CORS, ever" came from the second review
(2026-12-05); the Host check returned in the API review as owner default O18.

Notes: matches the code: the starter's `OriginRejectingFilter` (any `Origin`, including `null`, is 403; `Host` must
be an IP literal, `localhost` or a name in `home.allowed-hosts`; only the three health paths are exempt),
`ClientIdFilter` and `BodyLimitFilter`. The network half (ufw, Tailscale ACLs, Companion's loopback bind) is owner
configuration on the box and cannot be checked from the repo.

Amended 2026-12-11 (step 8, ADR-0030): see "Amendment" below. The decision is unchanged; the amendment says how the
Sonos art endpoints keep it.

## Context

The services control speakers and lights in a home. Their clients in v1 are all on the same box or the same LAN or
tailnet: Companion's buttons, deck-adapter, CineLight and liminal. Companion's Generic HTTP module can send a
fixed header but nothing interactive. Adding real authentication means key or token issue, storage on every client,
rotation, and a failure mode where the deck stops working because a token expired. On the other hand a browser on
the LAN is an attack path: a malicious page can POST cross-site, and DNS rebinding can make a page same-origin with
a service and read its state.

## Decision

- **No authentication in v1.** The trust boundary is the network: ufw default-deny on the box, the service ports open
  to the LAN subnet and `tailscale0` only, Tailscale ACLs limiting who on the tailnet reaches them, and loopback-only
  binds for deck-adapter and Companion.
- **No browsers.** Any request with an `Origin` header is 403 `forbidden-origin`; no endpoint ever sends CORS
  headers, and adding `@CrossOrigin` is a design change, not a fix.
- **A Host check** stops DNS-rebinding `GET`s: `Host` must be an IP literal, `localhost` or a configured name (a
  Tailscale MagicDNS name, say). It tracks no addresses, so a DHCP change breaks nothing.
- One platform filter covers every path except health, so it is deny by default and the place a token check slots
  in later.
- `X-Client-Id` is a label for logs, the outcome buffer and the deck's error display, **never** an input to
  authorization.
- Nothing replayable leaves a service: no media or stream URIs, tokens, IP addresses or raw device ids in responses
  or events.

## Options considered

- **Network boundary plus Origin and Host checks (chosen).** No credentials to manage; browser attacks are closed;
  the filter leaves a seam for a token. Cost: anything that reaches the port can control the devices.
- **API keys or bearer tokens per client.** Real authorization and audit, but Companion buttons would carry the
  secret in their config, every client needs storage and rotation, and it is a v1 cost for a LAN-only system.
- **mTLS.** Strong, but heavy for Companion and curl, and needs a private CA.
- **Origin rejection only** (the v3 plan). Stops cross-site POSTs, but not a rebinding page's `GET`s, which carry no
  `Origin`; the Host check was brought back for that (O18).
- **A Host allow-list of addresses.** Rejected earlier because a DHCP change would break it; IP literals pass
  instead.

## Consequences

- Good: zero setup for clients; curl works for debugging.
- Good: a browser can neither command nor read a service, by origin or by rebinding.
- Bad: any device on the LAN or the allowed tailnet, including a compromised smart device, can command every
  speaker and light. The volume cap limits how loud.
- Bad: a future browser client (the admin app, ADR-0022) must proxy server-side; it cannot call the services.
- Risk accepted: the boundary depends on owner configuration (ufw was inactive at the spike) that no test or deploy
  check verifies. A write API, an Apple Home bridge or anything outside the LAN needs authentication first.

## Related

- `docs/PLAN.md` §3.5 (clients and the LAN), §11 O11 and O18, §12 ("Host allow-list"); `docs/STEP-2.md` 2c
  ("Filters"); `docs/SETUP.md` (ufw, Companion's bind).
- `AGENTS.md` review focus 6, and the deliberate decisions on no auth, no CORS and `X-Client-Id`.
- ADR-0012, ADR-0013, ADR-0022.

## Amendment, 2026-12-11: art responses and art ids

Step 8 adds the first binary responses, `GET /v1/favourites/{alias}/art` and `GET /v1/rooms/{room}/art`
(ADR-0030). An image can be embedded cross-origin with `<img>` without an `Origin` header, so the Origin check alone
does not keep a LAN page from using or probing it. Every art response (200, 304 and every error) therefore carries
`Cross-Origin-Resource-Policy: same-origin`, `X-Content-Type-Options: nosniff` and
`Content-Security-Policy: default-src 'none'; sandbox`: a LAN page can neither embed the image nor tell art from
no-art by probing, and a body opened directly can run nothing. The art URI never leaves the service; state and the
catalogue carry a keyed hash of it (an HMAC keyed at each start), never an unkeyed hash that a client could confirm a
guessed URI against. Built in PR 8.0.

The admin app (ADR-0022, ADR-0029) has no login of its own: it is bound to loopback and reached through
`tailscale serve` or an SSH tunnel, so the tailnet ACL is its access control. That is this ADR's boundary, applied to
the one browser-facing app.

## Note, 2026-12-23: the radio relay

sonos-service listens on a second port for speakers, 8791/tcp (ADR-0037), with no authentication, as the boundary
here intends: it admits only the addresses of the household's known speakers, serves only the stations of favourites
it has learned, and takes no address from a request. `docs/SETUP.md` section 5 allows it from the speakers' subnet.
