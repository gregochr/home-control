# ADR-0027: Elapsed time is monotonic; the wall clock has named owners

## Status

Accepted, 2026-12-09, by planning (`AGENTS.md`, "Deliberate decisions"; built in the last monotonic-time follow-up,
H3 D2). Notes: the rule runs in platform-core, every service and the starter.

Amended 2026-12-15 (step 9.0, `docs/STEP-9.md` 2.3): `RampClock` joins the owners; see "Amendment" below. Not built
yet: it lands with the ramp runner (step 9b2).

## Context

The wall clock jumps: an NTP step, a manual change, a VM resume. Anything that measures how long something took, or
when it is due, on that clock can end early, hang or run long. H3 moved every such measurement in the services onto
the monotonic `Ticker` through `Deadline`, and left shims behind while the work was done in steps. Once the shims go,
nothing stops a later change from reading `Instant.now()` arithmetic again, so the rule has to be a build failure
and not a habit.

## Decision

- **Elapsed times and deadlines are on `Ticker`.** The wall `Clock` says what time it is, for timestamps that people
  read and for judgements that are about the calendar.
- **An ArchUnit rule (`WallClockRules`, in platform-core's test fixtures; one `WallClockArchitectureTest` in each
  module) enforces exactly this in `src/main`.** Every ban sees a direct call and a method reference alike:
  - everywhere: `Duration.between`, `ChronoUnit.between` (any `TemporalUnit.between`) and `until` on any `java.time`
    temporal, which turn two readings into a length of time;
  - everywhere except `Ticker`: `System.nanoTime()` and `System.currentTimeMillis()`;
  - outside the owners: `Instant.isBefore`, `isAfter` and `compareTo`; `now(..)` on any `java.time` class
    (`Instant.now()`, `LocalDateTime.now()` and so on); and the `Clock` and `InstantSource` types, whether a class
    depends on one or calls a method that takes or returns one.
  - **Not enforced**, because bytecode cannot show it reliably: ordering instants through a `Comparator` or a generic
    `Comparable.compareTo`, and arithmetic on epoch numbers read through an owner. Review catches those.
  - An owner that no longer exists, or no longer uses a clock, fails its own rule, and `WallClockRulesTest` proves
    each ban fails on a small violator class (in both forms) and passes on clean code.
- **The owners, each with its reason:**
  - sonos `ClockBeans` (wires the clock into the link), `LinkClocks` (carries it beside the ticker) and `Lease` (the
    one place that judges a lease, on both clocks: ADR-0025);
  - hue `BridgeTime`, `BridgeTrust` and `ChainPolicy` (certificate validity is a calendar date), `BridgeBeans` (wires
    the clock in) and `SnapshotRunner` (stamps a snapshot for display);
  - deck `VariableFeed` (the `*_sync_ts` Unix-second variables, and judging whether a remote failure is recent) and
    `CompanionBeans` (wires the clock to it);
  - starter `TimeConfiguration` (the one `Clock` bean) and the queue configuration and seams that hand it to the
    state store and the queues, for event and command timestamps;
  - platform-core `Ticker` (`forClock` and `following` turn a clock into a ticker, and it alone reads
    `System.nanoTime`); `StateStore` and `EventLog` (event timestamps); `QueueDependencies`, `CommandQueues`,
    `ResourceQueue`, `RunningCommand`, `Settler` and `ExecutionContext` (the command's accepted, started and
    finished times, and the clock handed to executors for timestamps).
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
- Ordering two timestamps from different processes stays possible, but only inside an owner. The deck's
  `VariableFeed` judges whether a remote failure is recent (10 s or less) on the wall clock, because the wall clock
  is the only time base two processes share; that is the one place a wall-clock age is the right measure.

## Related

ADR-0017, ADR-0025, ADR-0026; `docs/STEP-2.md` (`Ticker`, `Deadline`); `docs/STEP-4.md` ("Monotonic deadlines").

## Amendment, 2026-12-15: `RampClock`

Step 9's ramps take a `startAt`, a wall instant that clients send and read back (with `endAt`) in the `ramp` state
member, so a client can re-post a ramp after a restart (ADR-0021). The schedule itself must be on the ticker.
- **`RampClock`**, in platform-core's `command` package, is added to the owners: it converts a ramp's `startAt` into
  a ticker reading **once**, when the ramp command's executor resolves it (`startTick = nowTick + (startAt −
  clock.instant())`), and gives the wall instants the state shows. Every later wait, point and end is on the ticker,
  so a wall step after acceptance changes nothing.
- It is listed in platform-core's `WallClockArchitectureTest` with that reason. **No other owner is added** for
  step 9: the runner, the pacers and the services' ramp code use the ticker only.
- The risk accepted: a client whose clock is skewed by more than `home.ramps.max-lead` gets 400 for a `startAt` it
  believes is near.

### Second amendment, 2026-12-16 (step 9c): `RampWindow`

The 400 above is a wall-clock judgement made at intake, before any ramp exists, so it cannot use `RampClock` (which
converts a `startAt` once a ramp starts). `RampWindow`, in platform-core's `command` package, is added as an owner: it
reads the wall clock for exactly that judgement (is a `startAt` at most `max-lead` ahead and at most `max-duration`
behind, and is it already past), and for nothing else. The services pass it to their own validators, so a service
never touches a `Clock` for a ramp. Every wait a ramp makes is still on the ticker.
