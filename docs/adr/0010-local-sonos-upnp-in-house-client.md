# ADR-0010: Local Sonos UPnP with a client written here

## Status

Accepted, 2026-12-05, by the owner and planning (`CLAUDE.md`, "Sonos"; `docs/PLAN.md` §1 and §5; `AGENTS.md`,
"Deliberate decisions"). Sonos Connection Security left at UPnP on and Authentication off: owner, 2026-12-05
(PLAN §11 Q6). The NOTIFY token per SUBSCRIBE: STEP-4, 2026-12-07.

Notes: matches the code. The client is Spring-free in `sonos.upnp` (SOAP, `SecureXml`, parsers) and
`sonos.upnp.link` (SSDP, GENA, the NOTIFY listener on the JDK `HttpServer`), behind the `device` seam
(`SonosTransport`, `DeviceCalls`), and ArchUnit keeps `room` and `command` on the seam. Hardware checks (step 4e)
have not run yet; several choices (the https stream form, no-`res` favourites, AirPlay) are provisional until
then.

## Context

liminal uses the Sonos **cloud** API today, through `sonos-java-client`: OAuth, a household choice, sessions and
signed webhooks, with internet round trips for every press. The speakers also expose a **local** API: SOAP over
HTTP on port 1400, and UPnP GENA events (SUBSCRIBE with a callback, NOTIFY back). No maintained Java library for
the local API exists. Sonos can switch it off: the app's Connection Security settings control UPnP, and advisory
SSA-2025-0002 recommends turning UPnP off, because a LAN device can subscribe to events and read music-service
tokens. Community reports (unverified) describe a move to a partner-only LAN API on port 1443.

## Decision

- **Use the local UPnP/SOAP API**, not the cloud API. Discover speakers by SSDP from a fixed source port, with
  static seed addresses as a fallback; read the topology from any one speaker; subscribe to GENA events, received
  on a small JDK HTTP listener (Spring MVC does not route the `NOTIFY` method).
- **Write the client here**, Spring-free, behind a `device` seam, so a second implementation (for example the
  port-1443 API) could replace it without touching `room`, `command` or `api`.
- **Treat the speakers as untrusted on the wire**: every XML parser disables DOCTYPEs, external entities and
  XInclude; NOTIFYs are matched by a random per-SUBSCRIBE callback token and SID, checked for method, path,
  `Host` and source address, and only ever update displayed state (never drive a command or mark a player online);
  raw SOAP and NOTIFY bodies and URIs are never logged; the service connects only to speaker addresses on port 1400.
- A disabled API (HTTP 401/403 from a speaker) is a distinct state, `apiDisabled`, not an outage.

## Options considered

- **Local UPnP, client written here (chosen).** Fast, no internet or account dependency, full transport, grouping
  and volume control, and events. Cost: a large protocol client (SSDP, SOAP, GENA, DIDL), many quirks learned on
  hardware, and dependence on an API Sonos may restrict.
- **The Sonos cloud API** (what liminal uses). Supported and documented, but needs internet, OAuth and a public
  webhook endpoint, and adds an internet round trip to every press.
- **An existing library** (`node-sonos-http-api`, SoCo in Python). Mature, but not Java, so a sidecar process in
  another language with its own gaps, or a port.
- **The partner-only port-1443 LAN API.** Not available to this project; the seam leaves room for it.

## Consequences

- Good: presses work with the internet down, and events arrive in under a second.
- Good: the seam and the scrubbed XML fixtures make the client testable without speakers.
- Bad: one subscription per (speaker, service) per callback address, so the service must hold exactly one SID per
  pair and re-subscribe on 412; a second process subscribing from the same host would break it.
- Bad: the service needs host networking (ADR-0013) and firewall rules for SSDP replies and NOTIFYs.
- Risk accepted: Sonos may disable or restrict UPnP in a firmware update; the rooms then show `apiDisabled`, and the
  fallback is a new implementation of the seam.
- Risk accepted: NOTIFY content can be spoofed by a LAN device that sniffs a token; it is a display hint only.

## Related

- `docs/PLAN.md` §1 ("Sonos local API"), §5.2 to §5.9; `docs/STEP-4.md` 4a, 4b and "Interpretation choices";
  `docs/SPIKE-1C.md` C results.
- `AGENTS.md` review focus 3 and 6, and the Sonos deliberate decisions.
- ADR-0006, ADR-0013, ADR-0024.
