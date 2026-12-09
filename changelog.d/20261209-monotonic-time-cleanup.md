### Changed — the monotonic-time series ends: the migration shims go, and a rule keeps them gone (last of the follow-up PRs, D2)

Removed, with every caller and test moved over (no deprecation step):
- `ExecutionContext.deadline()` (the wall-clock `Instant` component), the five-argument constructor and `remaining()`. The context now holds a clock (for timestamps), a ticker and the deadline tick; `ExecutionContext.of(.., ticker, runTime)` builds one, and `runDeadline()` is the only deadline.
- `DeadlineExchange.send(Builder, Instant)` and the `Clock` its constructor took only for it: `new DeadlineExchange(client, maxBodyBytes)`.
- `Deadline.untilWallClock`, which no production code used any more.
- The `Clock` parameters that only built a `DeadlineExchange`: sonos `SpeakerClient` and `GenaClient`, hue `BridgeTransport`, the deck's `DeadlineRequestFactory`, and the unused clock in the deck's `StreamEnvironment`.
- Direct `System.nanoTime()` in the starter's `ClientIdFilter` (a log-only duration) and `SseSessions` (the shutdown budget): both read `Ticker.system()` now, and the shutdown budget is a `Deadline`.

Kept: `Ticker.forClock`, which the constructors that take only a clock and the tests use (it is `Ticker.system()` for the system clock).

New: `WallClockRules` (platform-core test fixtures) and a `WallClockArchitectureTest` in each service and the starter ban `Duration.between(Temporal, Temporal)`, `Instant.isBefore`/`isAfter`/`compareTo`, direct `System.nanoTime()`/`System.currentTimeMillis()` and the `java.time.Clock` type in `src/main`, except in a named list of wall-clock owners, each with a reason. platform-core is covered too, with `Ticker` the only reader of `System.nanoTime`. A listed owner that no longer exists or no longer uses a clock fails its own rule.
