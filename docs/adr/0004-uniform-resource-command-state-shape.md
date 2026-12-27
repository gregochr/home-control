# ADR-0004: One resource, command and state shape for every service

## Status

Accepted, 2026-12-05, by the owner and planning (`CLAUDE.md`, "Architecture": "Every device service has the same
shape"; `docs/PLAN.md` §3.1, §3.2 and §3.4; `docs/STEP-2.md`).

Notes: built in `platform-core` and the starter, and used by hue-service and sonos-service. A succeeded command's
`desired` is held for at most 3 s (`QueueConfig.DEFAULT`). Grouping commands that publish their re-read before
success (`settlesOnApply`, recorded in `AGENTS.md`) are step 4d and not in the code yet.

Amended 2026-12-10 (H5 decisions D1 and D2, built in H6b): see "Amendment" below. The decision above is narrowed,
not changed.

Amended 2026-12-15 (step 9.0, `docs/STEP-9.md` 2.7): the state gains a fourth member, `ramp`; see "Amendment,
2026-12-15" below. Not built yet: it lands in step 9b1.

Note, 2026-12-26: a play of a music service's item ([ADR-0040](0040-an-item-is-provider-type-and-id.md)) goes
wherever a favourite or stream play is named below.

## Context

Clients are many and varied: the deck through Companion's bodyless HTTP buttons, CineLight from a Plex webhook,
liminal's ramps, a future Apple Home bridge, an admin screen. Devices are slow and unreliable: Hue reports a
change about a second after it accepts it, a speaker can vanish mid-call, and the Hue bridge throttles. Clients
need a fast answer to a press, a way to learn the result when they care, and a view of state that doesn't flicker
back to the old value between a press and the device's report.

## Decision

- **Resources** are `/v1/{kind}/{key}` (`rooms/lounge`, `zones/cinema`, `bridge/home`, `household/home`), and
  actions are `/v1/{kind}/{key}/{action}`. A resource's identity includes its service (`hue:rooms/lounge`), used in
  events and by combining clients. `/v1` is versioned; a breaking change is `/v2` beside it. Inside `/v1` changes are
  additive and clients are tolerant readers.
- **Commands** validate, enqueue and return **202** with `{"commandId","status"}` and `Location:
  /v1/commands/{id}`; `status` is the real status at that moment. The outcome (`succeeded`, `failed` with a
  problem, `dropped_stale`, `superseded`, `merged`, `abandoned`) is kept in a 10-minute ring, served at
  `GET /v1/commands/{id}` and emitted as a `command` event. `Prefer: wait=N` (at most 10 s) waits for the final
  outcome.
- **State** per resource is `{"reported","desired","pendingCommandId"}`: `reported` from the device, `desired` the
  optimistic intent per command family, from queued and running commands and from **settling** (a succeeded
  result stays until the device reports it, 3 s pass, or a later dependent command succeeds).
- Synchronous rejection is only for what the request alone shows: 400, 404, 429 (queue full), 503 when the device is
  already known offline, and 409 for a self-join. Everything the device decides is a `failed` outcome.
- Conventions: `PUT` sets a property and is idempotent, `POST` performs an action; a `POST` with an optional body
  also accepts no body and no `Content-Type`, and an empty body counts as none (STEP-5, 5.1).

## Amendment, 2026-12-10: reserved members and the status resource

- `online` and `gone` are platform-defined members of `reported`. `online` means "commands to this resource's own
  device can work": a service folds every veto it knows into it (Sonos `apiDisabled`; Hue `tlsFailed` and
  `keyRejected`) and keeps the specific flags as diagnostics. The check at enqueue follows the same rule (Sonos reads
  the reported `online`, Hue the same live flags). It is not one guarantee: a command that also needs another
  resource (a Sonos transport, favourite or stream command needs the group's coordinator, and `members` names other
  rooms) can get 503 for that resource. `gone: true` means "left, commands get 404". `GoneState` lives in
  `platform-core`, and `ReportsOnline` marks a state that carries `online`. Both members are in
  `event-envelope.schema.json` and `docs/PLAN.md` 3.4.
- The Sonos household's `online` is true while any player is usable, as its command check refuses only when every
  player refuses; `apiDisabled` (any player refuses) stays a diagnostic.
- Lifting the flags into `ResourceState`, or a platform `available` flag computed from `AvailabilityCheck`, was
  rejected (`docs/H5-REVIEW.md` section 5): reserved members of `reported` are the smallest change that gives a
  client one rule, and the deck no longer special-cases a service.
- The service-status resource is `<statusKind>/home`. Every service has exactly one; the kinds stay `bridge` and
  `household`. **Decided:** `home` is not a reserved key, since reserving it would rename a real "Home" room. A room
  named "Home" is `rooms/home` beside the status resource, so a client identifies the status resource by its kind as
  well as its key.

## Amendment, 2026-12-15: the `ramp` member

- State per resource is `{"reported","desired","pendingCommandId","ramp"}`. `ramp` is platform-owned and additive,
  and in the schema and `openapi.json` it is **required and nullable**, like `desired`: always present, `null` with
  no ramp. It shows the active ramp (ADR-0021): its command id and key, the curve, the **resolved** `from` and
  `mirekFrom`, `to`, `mirekTo`, `durationMs`, `startAt`, `endAt`, `thenOff`, its `state` (`scheduled`, `running`,
  `ending`), and `failures` and `lastProblem` so a client can tell a struggling fade. After a rebase, `from`,
  `startAt` and `durationMs` describe the rebased curve, so re-posting the member as it stands resumes exactly.
- It is computed only when the resource's queue publishes its view, and a device report carries it through
  unchanged, so a report never erases it. It is removed at the ramp command's outcome event.
- A ramp does not use `desired` or `pendingCommandId`: its points leave both alone, and the ramp command's `desired`
  is the value before it (as a restore's is). So `reported` glides during a fade, and a 30-minute fade never shows
  as pending. A user command queued during a ramp shows in `desired` as always.
- A command may give its own settle timeout (`CommandSpec.settleTimeout()`, H5 D13), so the 3 s above is the
  default, not a rule: a Hue command with a transition waits `min(transitionMs + 3 s, 60 s)` (step 9s).
- `cancelled` joins the outcomes, with `cancelReason` and `byCommandId` (ADR-0033). Clients already tolerate unknown
  statuses and members, so both changes are additive inside `/v1`.

## Options considered

- **202 with command ids, outcomes and desired state (chosen).** A press never blocks on a device, the deck can show
  intent at once, and a client that cares can wait or follow events. Cost: the platform's largest piece of logic
  (planner, outcome store, settling), and clients must understand an asynchronous result.
- **Synchronous calls** (200 when the device answers). Simple for clients, but a slow or offline device blocks the
  caller (CineLight's Plex webhook hangs today for that reason), and a burst of presses cannot be merged.
- **Fire-and-forget 202 with no outcome.** Cheaper, but no client could learn a failure; the deck's error display
  and CineLight's fallback scene both need outcomes.
- **Reported state only, no `desired`.** Honest, but a second toggle within Hue's one-second report delay reads
  the old value and undoes the first.
- **Proportionality's proposal** (2026-12-05) to defer outcomes, SSE replay and desired state behind unchanged
  shapes; the owner kept the full scope.

## Consequences

- Good: a new device type adds kinds and commands, not conventions; every client reads every service the same way.
- Good: a family's `desired` makes two quick presses behave (toggle, then toggle back).
- Bad: settling hides an outside change (from the Hue or Sonos app) for up to 3 s after one of ours. Accepted and
  documented.
- Bad: 503 at enqueue is best effort; the outcome is the authority, so clients must handle both.
- Risk accepted: `status` and outcome values may grow; clients must tolerate unknown values.

## Related

- `docs/PLAN.md` §3.1 to §3.4 and §3.7; `docs/STEP-2.md` 2b and 2c; `AGENTS.md` ("Settling", "API contract").
- ADR-0005 (queues), ADR-0008 (events), ADR-0009 (problems), ADR-0015 (keys), ADR-0021 and ADR-0033 (ramps).
