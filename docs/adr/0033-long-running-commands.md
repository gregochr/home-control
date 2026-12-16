# ADR-0033: Long-running commands

## Status

Accepted, 2026-12-15, by planning, with the owner's answers to step 9's questions (`docs/STEP-9.md` 2.3, 2.7 and
2.9, plan v4, after two review lenses, three refuter passes and Codex on PR #129). It refines H5 decision D13 (the
ramp runner as a platform primitive).

Notes: the shape (`Cancelled`, `cancelReason`, `byCommandId`, the `ramp` member, always `null` until a ramp can be
created) is built, in step 9b1. The mechanism (`Ongoing`, the lane, the slot, the runner) lands in 9b2, and each
service turns ramps on in 9c (Hue) or 9d (Sonos).

## Context

Every command until step 9 runs once and ends: the platform's queue takes it, runs its executor, settles its
outcome and frees the worker (ADR-0005). A ramp (ADR-0021) is one resource's desired state over minutes or hours.
It must stay cancellable by the commands it competes with, under the same lock that orders them; it must not hold a
worker for its whole life, or nothing else on the resource could run; it outlives the 30 s `max-run` and the
10-minute outcome TTL; and its many device calls must not flood the outcome buffer, the event ring or
`GET /v1/commands`. A first design had the executor start the ramp through a ledger call, which left a window where
a ramp had touched a device but was not yet installed, and a second lock scope to race with.

## Decision

- **`Outcome.Ongoing(RampStart)`.** A ramp command's executor only resolves and validates; it makes no device call.
  It returns `Ongoing`, a new kind of executed result that is never settled as an outcome. The worker's `finish()`
  installs the ramp **in the same critical section that clears `running`**: it installs nothing if the queue was
  abandoned or the runner has stopped (then the command is `abandoned`), replaces any older ramp on the resource
  (`cancelled replaced`), publishes the view and hands the ramp to the runner. The first device call is the ramp's
  first point, so no ramp touches a device before it is in the slot.
- **`Outcome.Cancelled(CancelReason, by)`**, terminal, with status `cancelled`. The outcome JSON and the `command`
  event gain an optional `cancelReason` (`replaced`, `deleted`, `overridden`, `all-off`, `external-change`, `paused`,
  `device-offline`, `resource-gone`) and an optional `byCommandId`, read beside `intoCommandId`. It is `cancelReason`
  because a problem's `reason` already means something else in the same JSON.
- **The point lane.** A ramp's points are internal `CommandSpec`s in a separate lane of the resource's queue
  (`QueueView.points`). They run on the resource's worker, in queue order with user commands, so a point and a
  command never run at once on one resource. They never enter the outcome store, the event ring or
  `GET /v1/commands`; set no `pendingCommandId`, `desired` or settling value; don't count towards the 16-entry
  bound; have no family, so they never combine, supersede or cancel their own ramp; and every path that reads the
  running command or the queue skips them by name. A running point is still a `RunningCommand`, so the `running`
  liveness check trips on a wedged point as on a wedged command. A cancelled ramp's queued points are dropped, and a
  running one is fenced: it re-reads the cancel mark just before its device call, and the override waits for it,
  so the override's own call always lands last.
- **The queue-installed ramp slot in `QueueView`.** The slot (`ActiveRamp`) is mutable and touched only under the
  queue lock. Each critical section that changes it publishes an immutable `RampView`, and `QueueView(running,
  queued, points, ramp)` is published atomically, so a lock-free reader (status, `sequenceOf`, the runner, the
  pacers, the shutdown fallback) sees the command, the queues and the ramp as one consistent whole. Pending ramp
  commands (queued or resolving) are held beside the slot, so a ramp is cancellable from the moment it is accepted.
- **The `ramp` member.** `ResourceState` gains `ramp`, required and nullable, computed only in the queue's
  `publish()` from the slot, and carried through unchanged by device reports (ADR-0004, amended 2026-12-15).
- **Status and waiting.** The ramp command stays `running` until its final outcome, and its TTL starts then.
  `Prefer: wait` on `POST …/ramp` waits until the ramp is **installed** (202 `running`, `Preference-Applied: wait`);
  the `OutcomeStore`'s waiter gains that mode beside "until final", which every other wait keeps.
- **Shutdown.** The runner stops first; every ramp is settled `abandoned`, its points dropped and its member cleared
  before the queues drain, and every abandonment path does the same for a slot.

## Options considered

- **A long-running outcome installed by the queue (chosen).** One critical section, no second scope; the cost is
  new state in the most-reviewed class, kept in a package-private `RampLane`.
- **The executor starts the ramp through the ledger** (`startRamp`). Rejected (STEP-9 review M1): a window where a
  ramp has touched a device but is not installed, and a second lock scope.
- **A ramp holds the worker for its life.** Rejected: nothing else could run on the resource, so no press could
  cancel a fade.
- **A runner beside the queue with its own state and lock.** Rejected: cancellation and the next point would race
  across two locks, which PLAN step 9 rules out ("ramp state held under the resource queue's lock").
- **Points as ordinary commands.** Rejected: they would flood the outcome buffer and the event ring, show as
  pending, and be superseded or merged by the planner (ADR-0021).

## Consequences

- Good: a long-lived intent is built once, in the platform (D13), not as a runner per service.
- Good: a ramp is cancelled, rebased or replaced under the same lock and rules as any command on the resource.
- Bad: the queue core grows a lane, a slot and an install path; every path that reads the queue must skip internal
  entries, and each is named and tested.
- Risk accepted: a ramp outlives the outcome TTL and lives only in memory; a restart ends it, and the client
  re-posts it (ADR-0021, O10).

## Related

- `docs/STEP-9.md` 2.3, 2.7, 2.9 and 7; `docs/PLAN.md` §3.2, §3.4 and §10 step 9; `docs/H5-REVIEW.md` D13;
  `AGENTS.md` deliberate decisions on ramps.
- ADR-0004, ADR-0005, ADR-0021, ADR-0027.

## Implementation notes (step 9b2, the runner)

- **The runner exists only where a service supplies a `RampPacer`.** The starter builds `RampRunner` under
  `@ConditionalOnBean(RampPacer.class)`; with none, no runner is attached, a command that returns `Outcome.Ongoing`
  is settled `failed` (`internal`), and both services run as before.
- **The runner only ever `tryLock`s** (`RampOps.tryEnqueuePoint`), so the shared scheduler thread never waits on a
  queue lock; a miss retries within 250 ms. It wakes at the next due tick, at most every 5 s, and the liveness check
  `ramps` fails when a wake is more than 30 s late while ramps are tracked.
- **A point's result is a `PointApplied`.** `Succeeded` carrying one landed a call; `Succeeded` without it skipped
  the slot; `Failed` counts. An `END` that has not landed 60 s past its end becomes `failed`, `failedStep: ramp/end`.
- **The watch is asked only of an armed ramp that is not ending**, and inline for the ramp's own room; a covering
  ramp's verdict is applied after the member's lock is released. A watch that throws is logged and says nothing.
- **Ordering of points and commands is by acceptance sequence** (`pointFirst`), so a point never jumps a command
  accepted before it.
- **Marks for a member nudge are set before the nudge is enqueued** (and taken back if it is refused), and expire
  after the liveness limit.
- **`DELETE`** answers `Cancelled`, `NoRamp`, or `Ending` (409 `ramp-ending`, past a Sonos commit point), makes no
  device call, and adds a `HOLD` point when the device glides more than 2 s ahead.
- **Structure.** The lane is split to keep each class inside the Checkstyle limits: `LockedQueue` (lock, view,
  worker), `RampLane` (slot, points, cancel), `RampReactions` (nudges, reports, watch), `RampInstaller`,
  `RampDeletes`, `RampOps` (what the ledger and runner ask of a queue), `RampLink` (what queues ask of the runner).
