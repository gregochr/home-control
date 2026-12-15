# ADR-0021: Curved ramps belong to the services

## Status

Accepted, 2026-12-05, by the owner (PLAN §11 question 10, decisions O1 to O6 and O10). Planned for after v1 at
first; rolled into v1 on 2026-12-07 as PLAN step 9 (`CLAUDE.md`, "Scope for v1"; `AGENTS.md`, "Deliberate
decisions").

Notes: nothing is built yet. The design is in PLAN step 9 and, since 2026-12-15, in `docs/STEP-9.md`, which builds
it in PRs 9s to 9d. Until it lands, clients may step ramps themselves, and a ramp must not be added to a client of
ours as a "fix".

Amended 2026-12-15 (step 9.0, `docs/STEP-9.md`): see "Amendment" below. Where the code lives is refined (H5 D13),
and the Decision's cancellation rule is changed for a Sonos outside volume change (owner OD1).

## Context

liminal fades lights at dusk (a cubic brightness curve with colour temperature moving linearly), fades Sonos volume
for sleep (a logarithmic curve) and raises it for an alarm (a stepped wake curve). The owner cares about the shape
of each curve. Today liminal sends every step itself. If clients kept doing that through the services, each step
would be an ordinary command: it would enter the outcome buffer and the event ring (a 30-minute fade would flood
both), it would compete with other clients for the Hue limiter with no coordination, and nothing could tell a ramp
step from a user's press, so a press could not cleanly cancel or rebase a fade.

## Decision

- **A ramp is one resource's desired state over time, owned by the service**: `POST …/ramp` on a Hue room or zone
  and on a Sonos room (which sets every room of the group, each at its own cap); `DELETE …/ramp` cancels.
- **Named curves only** (`cubic`, `linear`, `logarithmic`, `wake`), each specified exactly and golden-tested against
  liminal's own calculators; no client-supplied point lists. Every curve runs from `from` to `to` in either
  direction and on either device (owners O21 and O22, 2026-12-08). A rising ramp is the falling one played backwards,
  so liminal can brighten lights at wake and raise or lower an alarm's volume. Golden tests cover the cases liminal
  uses today, and formula and mirror tests cover the rest. Points are placed where the value crosses each
  quantum, not at equal time steps.
- **Cancellation** by any other command in the ramp's family on the resource, by all-off, by a command on an
  overlapping group, or by an outside **Hue** change; a ramp's own points never cancel it. A volume nudge during a
  sleep ramp **rebases** (O2), and so does an outside **Sonos** volume change (amended 2026-12-15, OD1: this bullet
  said an outside change cancels, on either device); a pause ends the volume ramp (O4).
- **Points are internal**: they never appear in the outcome buffer, the event ring or `GET /v1/commands`; progress
  is a `ramp{…}` object in the resource's state.
- **A runner beside the queue** with an absolute schedule, chords for gaps longer than the bridge's maximum
  transition, and **one bridge-wide budget for all Hue ramps** (one ramp call per limiter slot, only when no command
  is waiting).
- **No durable ramp state.** After a restart a client re-posts the ramp with the same `rampKey`, the original
  `startAt` and the resolved `from` it saw; the schedule is a pure function of those (O10).

## Options considered

- **Ramps in the services (chosen).** Every client gets the same curve; only the service can settle a ramp against
  other commands and share the Hue budget fairly. Cost: a runner, cancellation rules, a shared budget and golden
  tests: the largest feature after the platform.
- **Clients step their own ramps** (today's liminal). No service work, but every client reimplements curves, floods
  events and outcomes, and can't coordinate with others on the bridge.
- **A generic ramp shape with client-supplied points.** Flexible, but every client's curve becomes untestable data;
  rejected (O5, and F17 in the API review: not before a second ramping device exists).
- **A separate "ramp service".** A client of both services, so it could not take the Hue limiter's ramp share or
  tell its own points from presses.
- **Durable ramp state in the service.** Survives a restart without client help, but the services persist nothing
  at run time, and a store adds a failure mode.

## Consequences

- Good: liminal and CineLight shed their curve code; a press during a fade does the expected thing.
- Good: several bedrooms fading together share the bridge without starving user commands.
- Bad: with N concurrent Hue ramps each room steps roughly every N seconds; smoothness is a hardware check.
- Bad: resume after a restart is the client's job, and a client that forgets to re-post loses the ramp.
- Risk accepted: the curves must match liminal exactly; a golden-test difference goes to the owner.

## Related

- `docs/PLAN.md` §10 step 9 and §11 question 10 (O1 to O6, O10); `CLAUDE.md`, "Scope for v1"; `AGENTS.md`
  deliberate decisions on ramps.
- ADR-0004, ADR-0005, ADR-0007, ADR-0033; `docs/STEP-9.md`; `docs/H5-REVIEW.md` D13.

## Amendment, 2026-12-15: curve maths in the platform, scales in the services; Sonos outside change rebases

Step 9.0, from `docs/STEP-9.md` (plan v4, every question answered by the owner on 2026-12-15).
- **Curve maths in `platform-core`, scales in the services.** H5 D13 put the runner in the platform and said "the
  curves … stay in the services". PLAN §2 says the platform holds no device knowledge. The curve code is split along
  that second line: `platform-core`'s new `ramp` package holds only device-free arithmetic (each curve's shape, its
  inverse, placing points by units; pure, no clock, no device), and each service defines its own `Scale` (what a
  unit is, the device's range, `linear`'s and `wake`'s steps): Hue brightness in hue-service, Sonos volume in
  sonos-service. Both services need the same arithmetic, and two copies would trip Sonar's duplication gate. This
  is a deliberate refinement of D13, also noted under D13 in `docs/H5-REVIEW.md`, not a reading of it.
- **The runner is in the platform** (D13): one `RampRunner` per service, which a service turns on by supplying its
  pacing policy (Hue: the bridge-wide budget; Sonos: the curve's own schedule) and a pure watch for outside changes.
  The queue installs a ramp itself when its command's executor returns a long-running outcome, and the ramp's
  points run in an **internal lane** of the resource's queue, on its worker, in order with user commands, and never
  in the outcome buffer, the event ring or `GET /v1/commands`. ADR-0033 records that mechanism.
- **A Sonos outside volume change rebases** the ramp, as a nudge does, on the ramp's room or a member (owner OD1,
  2026-12-15, was STEP-9 question 7, taking the plan's recommendation). A volume set from outside is treated as the
  same adjustment as a nudge from the deck (O2), so it moves the fade rather than ending it. A Hue outside change
  (`on: false`, a scene appearing, or brightness outside a band around the last two values sent) still cancels,
  `external-change`. Values inside the band of the last two values sent are the ramp's own, on both devices.
- **Cancel reasons** gain `device-offline` (an outage past `endAt + 60 s`) and `resource-gone`, and the outcome
  field is `cancelReason`, beside `byCommandId`.

The rest of the Decision stands. Cost: a platform package and an SPI where two service-local copies would have been
simpler to read; the duplication gate and D13's "build it once" outweigh that.
