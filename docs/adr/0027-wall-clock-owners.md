# ADR-0027: Elapsed time is monotonic; the wall clock has named owners

## Status

Accepted, 2026-12-09, by planning (`AGENTS.md`, "Deliberate decisions"; built in the last monotonic-time follow-up,
H3 D2). Notes: the rule runs in platform-core, every service and the starter.

## Context

The wall clock jumps: an NTP step, a manual change, a VM resume. Anything that measures how long something took, or
when it is due, on that clock can end early, hang or run long. H3 moved every such measurement in the services onto
the monotonic `Ticker` through `Deadline`, and left shims behind while the work was done in steps. Once the shims go,
nothing stops a later change from reading `Instant.now()` arithmetic again, so the rule has to be a build failure
and not a habit.

## Decision

- **Elapsed times and deadlines are on `Ticker`.** The wall `Clock` says what time it is, for timestamps that people
  read and for judgements that are about the calendar.
- **An ArchUnit rule bans, in `src/main`:** `Duration.between(Temporal, Temporal)`; `Instant.isBefore`, `isAfter` and
  `compareTo`; direct `System.nanoTime()` and `System.currentTimeMillis()`; and the `java.time.Clock` type, apart
  from a **named list of wall-clock owners**. Only `Ticker` may read
  the two system sources. The rule is `WallClockRules` in platform-core's test fixtures, used by
  one `WallClockArchitectureTest` per module. An owner that no longer exists or no longer uses a clock fails.
- **The owners, each with its reason:**
  - sonos `ClockBeans`, `LinkClocks`, `Lease`, `SubscriptionBook`, `SubscriptionManager`: the wall half of a
    subscription lease, and the plumbing that carries the clock to it (ADR-0025);
  - hue `BridgeTime`, `BridgeTrust`, `ChainPolicy`, `BridgeClient`, `BridgeBeans`: certificate validity is a
    calendar date, and the others only pass the clock to it; `SnapshotRunner` stamps a snapshot for display;
  - deck `VariableFeed`: the `*_sync_ts` Unix-second variables, and ordering the services' failure timestamps;
    `CompanionBeans` wires the clock to it;
  - starter `TimeConfiguration` (the one `Clock` bean) and the queue configuration and seams that hand it to the
    state store and the queues, for event and command timestamps.
- **platform-core owners:** `Ticker` (`forClock` and `following` turn a clock into a ticker, and it alone reads
  `System.nanoTime`); `OutcomeStore`, `Watchdog` and `Subscriber` (their clock-only constructors take the ticker
  that goes with the clock); `StateStore` and `EventLog` (event timestamps); `QueueDependencies`, `CommandQueues`,
  `ResourceQueue`, `RunningCommand`, `Settler` and `ExecutionContext` (the command's accepted, started and finished
  times, and the clock handed to executors for timestamps).
- **The suspend rule.** The ticker stops while a host sleeps and the wall clock does not. Where the real world keeps
  counting through a suspend, the owner reads both and the earlier end wins; the one case is the Sonos lease
  (ADR-0025). Everywhere else the ticker alone is right, and a wall-clock fix would break those timers the other way.

## Options considered

- **Freeze the current state.** Record today's violations and fail only on new ones. Rejected: it leaves the old
  wall-clock arithmetic in place, and a frozen list is the budget the project's gates avoid (ADR-0017).
- **Ban `Clock` outright.** Rejected: timestamps, certificate dates and the lease's wall half need a clock, and
  passing `Instant`s around instead only hides the same reads.
- **A named owner list (chosen).** It costs a line per owner in a test, and keeps every wall-clock read reviewable.

## Consequences

- Adding an owner is a reviewed change, with a one-line reason; it is not done to make a build pass. A measurement
  belongs on a `Deadline`; an owner is only for a timestamp that people read or a calendar judgement.
- A new class that touches `Clock` fails until it is listed or rewritten, which is the point.
- Ordering two timestamps from different processes stays possible, but only inside an owner.

## Related

ADR-0017, ADR-0025, ADR-0026; `docs/STEP-2.md` (`Ticker`, `Deadline`); `docs/STEP-4.md` ("Monotonic deadlines").
