# ADR-0012: Companion on the host; buttons call services; the adapter pushes

## Status

Accepted, 2026-12-05, by the owner and planning (`CLAUDE.md`, "Architecture"; `docs/PLAN.md` §7). Spike 1c
confirmed the custom-variable route and its lack of auth (2026-12-05). Companion bound to `127.0.0.1`: owner, O11.
The adapter's endpoints, its own tolerant reader and "no catalogue read" were refined in `docs/STEP-5.md`
(2026-12-07, coordinator defaults for the owner to confirm).

Notes: deck-adapter is not built yet (steps 5a to 5d); only the platform pieces it needs (5.0, 5.1) are merged.
`AGENTS.md` still says Companion's port "is protected by ufw", while PLAN §3.5 now relies on the loopback bind;
both are true, but the loopback bind is the control that matters. The `companion/` folder does not exist yet
(step 6).

## Context

The deck is a Stream Deck Mini on a headless box, driven by Bitfocus Companion, which owns the USB device and is
configured through its web UI. Companion's Generic HTTP module can call any URL on a press. Companion has custom
variables that button feedbacks can read, settable with `POST /api/custom-variable/<name>/value` (a JSON string body; `text/plain` is trimmed and cannot be empty in 5.1.3, see PLAN §1); an
unknown variable is 404, and the route has no auth (the admin password guards only the web UI). Companion's own
expression feedbacks re-evaluate on its clock, so staleness can be shown without polling.

## Decision

- **Companion runs on the host** as a systemd service, installed with the official `install.sh`, not in a
  container. It is bound to `127.0.0.1`; its web UI is reached through an SSH tunnel or `tailscale serve`.
- **Buttons call the services directly** (a bodyless `POST` with `X-Client-Id: deck`), so presses keep working
  while the adapter is down; only feedback goes stale.
- **deck-adapter is a client**, not a device service: it follows both services' event streams (ADR-0008) and pushes
  what the deck shows into Companion custom variables. Companion never polls. The adapter shows intent (a family's
  `desired` before `reported`), pushes only changes (coalesced, at most 20 a second, one at a time, each with an
  overall deadline), re-pushes everything every resync period, and keeps per-service freshness timestamps that the
  buttons grey out on.
- The adapter reads the wire format with **its own tolerant reader**, never `platform-core`'s state, codec or
  command types, so the pacts test something real (ADR-0018). It serves only health and `GET /v1/variables` (names
  and push status, never values), on loopback.
- The variables must exist in Companion first, so the exported Companion config defines them all.

## Options considered

- **Host Companion, direct buttons, pushing adapter (chosen).** Each part does one job; presses don't depend on the
  adapter; no polling. Cost: a third process, and variables that must be created by hand or by import.
- **Companion in a container.** Uniform with the services, but it needs the USB device and udev rules passed
  through, and the official installer targets the host.
- **Buttons through the adapter.** One place for client logic (it could show refused presses), but the adapter
  becomes a single point of failure for every press. Rejected (STEP-5 open question 3 keeps the default).
- **Companion polling the services** (its HTTP feedbacks). No adapter, but polling load, staleness between polls,
  and logic in Companion's config rather than tested code.
- **A Companion module written for these services.** Native, but a plugin in another ecosystem to maintain.

## Consequences

- Good: a press reaches the device even with the adapter down; `deck_sync_ts` and `*_sync_ts` show what is stale.
- Bad: a press refused at enqueue (offline room, full queue) never reaches the event stream, so the deck can't show
  it; only `_online` hints at it.
- Bad: Companion's custom-variable route has no auth; the loopback bind is the only thing keeping it off the LAN,
  and it is an owner change on the box, not something the repo enforces.
- Risk accepted: the route is in Companion's main HTTP API and may change in a later Companion release (the 5.1 REST
  API has no custom-variable route yet).

## Related

- `docs/PLAN.md` §1 (Companion), §3.5, §7; `docs/STEP-5.md` ("What the adapter is", "Interpretation choices", "Open
  questions"); `docs/SPIKE-1C.md` D results; `docs/SETUP.md`.
- `AGENTS.md` deliberate decisions on Companion, `EmptyBodyFilter` and deck-adapter.
- ADR-0001, ADR-0008, ADR-0014, ADR-0018, ADR-0023.
