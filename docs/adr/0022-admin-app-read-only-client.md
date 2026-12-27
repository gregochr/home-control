# ADR-0022: The admin app is a separate, read-only client

## Status

Accepted, 2026-12-08, by the owner ("read only admin app is fine for now"), confirming the default planning took
on 2026-12-07 (`docs/PLAN.md` §10 step 8;
`CLAUDE.md`, "Scope for v1": "read-only, inside the LAN/Tailscale boundary"). Admin screens as a separate client
date from the API review of 2026-12-05; rolled into v1 by the owner on 2026-12-07.

Notes: the module and the Devices screen are built (PR 8a); the rest is steps 8b to 8d. Four screens exist as mockups (devices, discovery and keys, commands and
health, favourites and scenes). The artwork proxy on sonos-service, which the admin app needs, is part of step 8.
The owner confirmed the read-only default on 2026-12-08, "for now": editing can be revisited after v1.

Amended 2026-12-11 (narrowed, confirmed by the owner; `docs/STEP-8.md`): see "Amendment" below.

## Context

The owner wants admin screens: what each service has discovered, its keys and pins, recent command outcomes and
health, favourites and scenes with artwork. The services reject every browser origin (ADR-0014), have no
authentication, and keep their configuration in a read-only mounted YAML file. Editing pins from a UI would need a
config write API, which in turn needs authentication. The screens also want album art, which lives on the speakers
behind URIs that must never leave sonos-service.

## Decision

- **The admin app is a separate client**, never part of a service: it reads `GET /v1/catalogue`, `GET /v1/state`
  and `GET /v1/commands` like any other client and proxies server-side, so the browser never calls a service.
- **In v1 it is read-only**: no config write API. To change a pin it shows the YAML to copy into `config.yaml`.
- **It stays inside the LAN and Tailscale boundary**, listening only on loopback or the Tailscale address, so it
  needs no authentication beyond what the services already rely on.
- **Artwork comes through sonos-service**: `GET /v1/favourites/{key}/art` and `GET /v1/rooms/{room}/art` fetch the
  image from a known speaker only (no SSRF), with a bounded cache, a size limit, a content-type allowlist checked on
  the bytes, and a deadline, so no speaker address or media URI leaves the service.
- A write API, and the authentication it needs, stay after v1.

## Options considered

- **Separate, read-only, boundary-only client (chosen).** No new trust boundary in v1, and the services stay free
  of UI concerns. Cost: pins are still edited by hand in YAML.
- **Admin endpoints and pages inside each service.** No extra app, but a UI in every device service, and browser
  access would need CORS or same-origin pages, against ADR-0014.
- **A read-write admin app with authentication.** The real end state, but it needs a config write API, a store for
  changes the services can reload, and auth everywhere; too much for v1.
- **No admin app; curl and logs.** Free, but the owner wants the screens, and discovery and pinning are hard to
  follow without them.

## Consequences

- Good: the app is a second real client of the API (after deck-adapter), which tests it from another angle.
- Good: the artwork proxy keeps the "nothing replayable leaves the service" rule.
- Bad: a fourth process to build, deploy and keep within the release unit (ADR-0023).
- Bad: the artwork proxy is the first endpoint where a service fetches on a client's behalf, and its SSRF rules must
  hold.
- Risk accepted: if the owner later wants editing, it needs a config write API and authentication first.

## Related

- `docs/PLAN.md` §10 step 8 and §3.5; `CLAUDE.md`, "Scope for v1" and "Out of scope for v1".
- ADR-0001, ADR-0014, ADR-0015.

## Amendment, 2026-12-11: loopback only, and the app relays art

Narrowed, not changed; confirmed by the owner with the step 8 plan (`docs/STEP-8.md`, decision 4 and "Owner
decisions" 2).
- **Loopback only.** The app listens on `127.0.0.1:8784` and never on the Tailscale address this ADR allowed.
  `server.address` is fixed, and `BindCheck` fails startup unless it is a loopback IP literal (parsed, never
  resolved), unless a separate management port is loopback too, and if the address actually bound is not loopback,
  so no environment override can put the app on the LAN. Reasons: the image's health check and the deploy and release
  scripts probe `127.0.0.1`; after a reboot `tailscale0` may have no address when the container starts; and
  `tailscale serve` gives the tailnet HTTPS and ACLs with no change to the app.
  `BindCheck` and its two listeners are shared since step 13b.0 (`platform-core` and the starter's `web.bind`), for
  the history app as well; an app must ask for them, and the device services, which listen on the LAN, do not.
- **Reached by `tailscale serve` or an SSH tunnel, never Funnel.** The app has no login; the tailnet ACL is its
  access control (ADR-0014). It trusts no `X-Forwarded-*` header and never reads `Tailscale-User-*` headers.
- **It relays art and checks it again.** The browser loads art from the app's own origin (`/art/sonos/…`); the app
  fetches it from sonos-service's art endpoints (ADR-0030) and serves it only if the bytes are a JPEG or PNG of
  bounded size and dimensions, so nothing but an image is served from its origin.
- The pages themselves (server-rendered, no JavaScript, read on request) are ADR-0029.

## Amendment, 2026-12-27: a search box that changes nothing (step 12.3e)

The app reads a third service, music-service, and its Music page searches Apple Music through it with a GET form
(ADR-0029's amendment). It stays read-only: nothing is written, and the page shows the lines to copy into
`music.yaml`, as it shows YAML for pins. A search does spend a shared limit (ADR-0042), so it runs only for a request
the browser does not mark as coming from another site.

