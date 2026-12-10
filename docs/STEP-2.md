# Step 2: the platform modules

Status: **plan v2** (2026-12-05), revised after three adversarial reviews: queue semantics and concurrency; Boot
4.1, Spring Framework 7 and Jackson 3 feasibility, checked against the resolved jars; and proportionality and gate
fit. The detail behind it is in `docs/PLAN.md` §2, §3, §8 and §9, which this PR updates to match. The review log is
at the end.

## Scope and split

Step 2 builds what every device service shares, before any service exists. It lands as **four PRs**, in order.
Each depends on the one before. 2a and 2b are merged. **2b.1** was added by the API review of 2026-12-05 (PLAN §11,
question 10) and goes in before 2c:

| PR | Module | Contents |
|---|---|---|
| **2a** | `platform-core` | Identity, problem types, the time, liveness and watchdog seams, `DeviceText`, the state store, the event log and its subscribers, the event JSON codec and schema, and the test-fixtures jar |
| **2b** | `platform-core` | Command specs and outcomes, the enqueue planner, the per-resource queue and worker, `desired` with settling, the outcome store, `PreferWait` parsing |
| **2b.1** | `platform-core` | Amendments to 2a and 2b from the API review: `register` after start, `supersedeQueued`, three problem types, the `abandoned` outcome, and optional client and time fields in `command` events |
| **2c** | `platform-spring-boot-starter` | Two auto-configurations, problem JSON, the filters, the `/v1` endpoints, SSE, `Prefer: wait`, health and liveness, the shutdown lifecycle, and environment defaults |

The queue depends on the state store, not the reverse, so 2a comes first.

**Moved out of step 2** (PLAN §10 updated):
- **To step 3, with hue-service:**
  - the OpenAPI drift test;
  - `openapi-diff` in CI, which must tolerate `main` having no `openapi.json` yet;
  - the starter's springdoc metadata for `/v1/state`, `/v1/events`, `/v1/commands/{id}` and problem responses. That
    means retrofitting the starter in step 3, which is accepted.
- **To step 5, with deck-adapter's first pact:** the `pacts/` stale check and provider verification. "A missing
  pact fails" would break hue-service's build in step 3, so step 3 adds no provider pact test.

Every gate stays as it is. The one configuration change is in 2c: the starter's pom turns off PIT's
`failWhenNoMutations`. By design, every starter class sits in the PIT-excluded `platform.web` package and is
covered by JaCoCo through tests tagged `spring`, so PIT finds nothing to mutate there and would otherwise fail the
job. That is not a lower threshold, but it is a build-config change, so the PR calls it out for the owner.

## Concurrency rules (all three PRs)

These rules are stated first because the reviews found deadlocks without them:

1. **Lock order:** a resource's queue lock, then the global state-store lock. Never the reverse.
2. **Nothing that holds the state-store lock calls out:** not into a queue, not into service code, and not into a
   subscriber's delivery. Under that lock, events are only appended to the ring and to subscriber queues.
3. **`updateReported(id, value)`** is called by services from their event loops. It goes through the resource's
   queue: `queue.onReported(value)` takes the queue lock, updates settling, then takes the state lock to store and
   emit.
4. **Service hooks are pure and non-blocking:**
   - `covers`, `combineWith`, `desired` and `FamilyProjection` run under the queue lock;
   - their Javadoc says they must not block, lock or call out;
   - `AvailabilityCheck` runs **before** the queue lock is taken and reads cached state only.
5. **Device locks belong to the executor**, never to the platform. That covers Sonos's topology and coordinator
   locks and the Hue bridge limiter. The platform promises one command at a time per resource, in order.

A stress test in 2b runs concurrent enqueues, `updateReported` calls and settle timeouts on one resource, under a
timeout that fails on deadlock.

## 2a: `platform-core`, foundations

Package `org.gregochr.home.platform.core`, with sub-packages by concern. ArchUnit's allow-list stays the JDK,
SLF4J and Jackson 3.

### Identity

- `ResourceKind`: the same format rules as `ResourceKey` (`rooms`, `zones`, `scenes`, `bridge`).
- `ResourceId(ResourceKey service, ResourceKind kind, ResourceKey key)`, with `path()` (`rooms/lounge`) and
  `identity()` (`hue:rooms/lounge`). It only formats, with no parsing of the identity form: nothing in v1 receives
  one.

### Problem types

- `ProblemType` is an enum, each entry with a slug and an HTTP status. `type` is `urn:home-control:problem:<slug>`.
- These are PLAN §3.1's types, plus the ones the reviews found missing:

  | Slug | Status | Used for |
  |---|---|---|
  | `unknown-resource` | 404 | an unknown room, zone or scene |
  | `not-found` | 404 | an unknown path, an unknown, expired or malformed command ID |
  | `invalid-request` | 400 | |
  | `method-not-allowed` | 405 | |
  | `not-acceptable` | 406 | |
  | `unsupported-media-type` | 415 | |
  | `forbidden-origin` | 403 | |
  | `conflict` | 409 | |
  | `stale` | 409 | |
  | `queue-full` | 429 | |
  | `device-offline` | 503 | |
  | `api-disabled` | 503 | |
  | `rate-limited` | 503 | |
  | `shutting-down` | 503 | a command arriving after shutdown starts |
  | `subscriber-limit` | 503 | the 33rd `/v1/events` subscriber |
  | `payload-too-large` | 413 | a request body over the limit |
  | `device-error` | 502 | the device answered with a fault we can't map to a better type |
  | `device-timeout` | 504 | the device did not answer in time |
  | `internal` | 500 | an executor bug; the detail never carries a stack trace or exception message |

- `Problem(ProblemType type, String title, String detail, Map<String,String> extensions)` and
  `CommandRejectedException(Problem)`.

### Time, liveness and the watchdog

- `Clock`, plus a `Scheduler` interface (`schedule`, `scheduleAtFixedRate`, cancellable handles). The production
  version wraps a `ScheduledExecutorService`.
- **`Ticker`, the monotonic seam** (`LongSupplier` of nanoseconds, `Ticker.system()` is `System::nanoTime`). The
  rule: **wall time (`Clock`) is for display and for timestamps people read; ticker time is for elapsed time and
  deadlines** (how long a command has waited or run, an outcome's age, a failing check's age, a subscriber's
  idle time, the run deadline `ExecutionContext.runDeadline()`). The wall clock jumps (NTP, a VM resume); the
  ticker never does. `Ticker.forClock(clock)` is for tests and for the constructors that take only a clock: it
  is `System::nanoTime` for the system clock and follows any other clock. The starter wires one `homeTicker`
  bean (`Ticker.system()`, replaceable), so a service with a clock of its own gets monotonic durations anyway.
  `Ticker.system()` is one shared instance.
- **`Deadline`, the one way to say "by when"** (`time.Deadline`): a tick on a ticker, carrying that ticker.
  `Deadline.after(ticker, duration)` and `Deadline.at(ticker, tick)` are the only roots (there is no
  wall-clock `Instant` bridge: it was a migration shim and went in H3 follow-up D2); `remaining()`, `remainingNanos()` and
  `hasPassed()` (no time left, so a deadline exactly now has passed) each read the ticker once; `atMost(Duration)`,
  `earlier(Deadline)` (a tie returns `this`; a deadline on a different ticker instance is an
  `IllegalArgumentException`) and `plusNanos(long)` derive new ones. Differences are taken as `a - b` so a wrapping
  ticker still orders, and offsets from now saturate at about 146 years (`Long.MAX_VALUE / 2`). A deadline has no
  `equals`. It is passed down so that a retry gets only what is left, which a `Duration` would not give it.
  `ExecutionContext.runDeadline()` is the command's only deadline (the context holds a ticker and a tick, no
  `Instant`; `ExecutionContext.of(.., ticker, runTime)` makes one); `DeadlineExchange(client, maxBodyBytes)` holds no
  clock, and `send(request, deadline)` or `send(request, duration)` reads the time left once and sends within it.
- **`Waiter.awaitUntil(Condition, Deadline)`:** may return before the deadline (a signal, or a spurious wake-up), so
  a caller checks `hasPassed()` before it gives up; it returns false when the time ran out. `ClockWaiter` holds no
  clock: it awaits `remainingNanos()` and returns false at once if that is zero or negative.
- **The test-fixtures jar** (`platform-core` `test-jar`):
  - it contains only the package `org.gregochr.home.platform.core.testing`, using `<includes>`, so no test classes
    ship to services;
  - `ManualScheduler` owns a `ManualClock`; `advance(Duration)` moves the clock and runs every task due up to
    the target in time order, including tasks those tasks (or another thread) schedule, atomically;
  - `ManualTicker`, a ticker a test advances by hand, and `ManualClock.tickWith(...)`, which gives the clock's
    ticker a source of its own (`advance` does not move it) so a test can step the wall clock either way while
    durations stay put; `ManualClock.coupleTicker(ManualTicker)` is the coupled mode: `advance` moves the wall
    clock and the ticker together (held as one value, so never torn) and `jumpTo` moves only the wall clock,
    as real time behaves. The mode, instant and tick are one value, so modes exclude each other airtight.
    `ManualClock` is a `FollowedClock`: `Ticker.forClock(clock)` returns its one following ticker (epoch nanos),
    which is what a test uses (`Deadline.after(clock.followingTicker(), ..)`), so those deadlines can be compared
    and `ManualClock.momentOf(deadline)` can recognise them. `ManualClock.ticker()` is also one instance;
  - `ManualScheduler` keeps its due times on the coupled ticker's axis in coupled mode, so a step of the wall clock
    fires no timer; otherwise it keeps them on the clock's instants, as before, and leaves a separate ticker alone;
  - `AdvancingWaiter` advances the clock by `remaining()` and throws `AssertionError` for a deadline on a ticker
    the clock does not move; `ParkingWaiter` records each wait as a `Deadline` (`deadlines()`) and as the
    wall-clock moment it stands for (`untils()`, from `ManualClock.momentOf`), deduplicated per thread by tick, and
    throws `AssertionError` for a deadline on a ticker unrelated to the clock;
  - `RecordingSubscriber`;
  - a `FakeCommandSpec` builder, added in 2b.
- **Dockerfile:** `-Dmaven.test.skip=true` becomes `-DskipTests`. A service's test-scoped dependency on the
  test-jar must resolve, which needs test classes to compile. Image builds take a few seconds longer.
- `LivenessRegistry`: named checks, each a `Supplier<Liveness>` that is **computed, not pinged**, returning
  healthy or failing with a reason. The registry publishes changes as listener callbacks; 2c turns them into
  Spring `AvailabilityChangeEvent`s.
- `Watchdog`:
  - every 5 s it evaluates the registry;
  - a check failing continuously for 60 s logs the reason at ERROR, then calls `Halter.halt(int)`;
  - core holds only the `Halter` interface. Production uses the method reference `Runtime.getRuntime()::halt`
    from 2c's auto-configuration, so there is no uncoverable body;
  - add no SpotBugs exclusion unless the build actually reports one.

### Text

`DeviceText.sanitize(String, int maxLength)` strips control characters, `$(` sequences and bidi overrides, and
cuts the text on a code-point boundary.

### State store and event log

- **`ResourceState`:**
  - `reported`: a service record, compared with `equals`;
  - `desired`: a map from family name to value, or `null` when empty;
  - `pendingCommandId`: the newest queued or running command, or `null`.
- **`StateStore`** holds one global lock. Its update methods are package-private, and the queue (2b) and
  `onReported` call them per the concurrency rules.
  - An update emits a `state` event only if the new `ResourceState` differs from the stored one. That is the
    radio-metadata rule from the spike (C4). The exception: a resource's **first appearance is always
    announced**, even as `ResourceState.EMPTY`, so a client already following the stream learns of a resource
    registered later, and a resumed replay includes it. A second empty update changes nothing and emits nothing.
- **`EventLog`**, under that lock:
  - `seq` per service, and `epoch`, a random UUID at start;
  - a ring of 1,000 events;
  - `Event(EventType type, ResourceKey service, String resource, long seq, String epoch, Instant ts, Object data)`.
- **`subscribe(String lastEventId)`** returns `Replay(events)` or `Snapshot(event)`.
  - It replays only if the ID parses, the epoch matches, and `seq + 1` is still in the ring.
  - It parses `<epoch>-<seq>` with `lastIndexOf('-')`, because the epoch contains hyphens.
  - Anything else gets a fresh snapshot: a malformed ID, a wrong epoch, a `seq` ahead of the service, or a gap.
- **`Subscriber`:**
  - one ordered queue of 256 entries; a new `state` event removes that resource's pending one and is appended at
    the tail;
  - heartbeats go through the same queue, so there is a single writer;
  - delivery is a `SubscriberSink` seam that 2c implements with `SseEmitter`;
  - a full queue, or a sink blocked for 30 s, closes the subscriber;
  - at most 32 subscribers, and `subscribe` refuses the 33rd with `subscriber-limit`;
  - closing releases the slot first, then closes the sink on a separate virtual thread. It never closes it from
    the scheduler or a lock holder, because closing can block behind a stalled write.
- **`EventCodec`** (Jackson 3 `JsonMapper`) owns the wire shape, so it's tested in one place. Field order is fixed
  with `@JsonPropertyOrder`, and `ts` is ISO-8601 UTC with milliseconds.
  - **Envelope:** `type`, `service`, `resource`, `seq`, `epoch`, `ts`, `data`. `resource` is omitted on
    `snapshot`.
  - **`snapshot.data`:** `{"resources":{"rooms/lounge":<state>,…}}`.
  - **`state.data`:** `{"reported":{…},"desired":{"<family>":…}|null,"pendingCommandId":"…"|null}`.
  - **`command.data`:** `{"commandId","command","status","intoCommandId"?,"noop"?,"problem"?,"clientId"?,
    "enqueuedAt"?,"startedAt"?,"finishedAt"?}`, with `status` one of `succeeded`, `failed`, `dropped_stale`,
    `abandoned`, `superseded` or `merged`, and the times formatted like `ts`.
- **Schema:** `platform-core/src/main/resources/schema/event-envelope.schema.json`, covering all four types.
  - The test validates golden events of each type, and fails one with a missing field.
  - Validator: networknt `json-schema-validator` **3.0.6**, test scope. It is built on Jackson 3, and that version
    is the one compatible with Boot 4.1.2's managed Jackson 3.1.7. If the enforcer's upper-bound check still
    objects, choose the nearest version that passes, and say so in the PR.

### 2a tests

All plain JUnit with `ManualScheduler`.
- **ArchUnit:** a test-only rule (`@AnalyzeClasses` with `OnlyIncludeTests`) bans `Thread.sleep`, in a class
  named `*ArchitectureTest`.
- **Boundary tests for every threshold,** because PIT's `STRONGER` mutators change `>` to `>=`:
  - 1,000 ring entries, 256 subscriber-queue entries, 32 subscribers;
  - the 30 s stall;
  - the 60 s watchdog, with ticks at 55, 60 and 65 s.
- **Event log:**
  - replay just inside the ring, and a snapshot just outside it;
  - wrong epoch, malformed ID, `seq` ahead of the service;
  - no partial replay;
  - `seq` order equals delivery order under concurrent updates.
- **State store:** an equal update emits nothing; a changed `desired` or `pendingCommandId` emits.
- **Subscriber:** coalescing moves the event to the tail; a full queue closes; a stall closes, and the slot is
  released before the sink closes; the 33rd subscriber is refused; heartbeats are ordered with events.
- **Watchdog:** halts after 60 s of continuous failure and not before; recovery resets the count.
- **Codec:** golden JSON for every event and outcome type, and the schema checks above.
- **`DeviceText`:** control characters, `$(`, bidi overrides, and surrogate pairs at the cut.

## 2b: `platform-core`, commands and queues

### Command specs

A service describes each command type with a `CommandSpec`. The platform never sees a device type.

```java
public interface CommandSpec {
    String name();                              // "volume-up", for logs and outcomes
    Optional<CommandFamily> family();           // the state it replaces wholesale; empty for relative commands
    Set<CommandFamily> dependsOn();             // families whose state it reads or acts through
    boolean readsAtRunTime();                   // toggle, playpause, group/toggle
    Optional<Duration> staleAfter();            // dropped_stale if not started in time
    boolean covers(CommandSpec earlier);        // asked only for the same family
    Optional<Combination> combineWith(CommandSpec earlierAdjacent);   // Merged(spec) or CancelOut
    Object desired(Object before);              // this command's target for its family; null before = unknown
}
```

- **Staleness is separate from reading at run time,** so `playpause` fits. It reads at run time and goes stale
  after 5 s, has no family, and depends on `grouping`.
- **Invariants, checked at enqueue.** Breaking one throws `IllegalStateException`, so a service's bug fails its
  tests:
  - a command with a family and `readsAtRunTime` must depend on its own family;
  - a command with no family has no `desired` (it returns `before`) and is never superseded.
- **`CancelOut` is only for pairs whose net effect is exactly nothing**, as the `CommandSpec` Javadoc says.
  - A Hue room toggle pair cancels.
  - `group/toggle` and `playpause` pairs never do, because their end state can differ from the start.
- **`combineWith` and `covers` must return the same answers for equal arguments.** The planner may call them
  more than once.

### Outcomes

`Outcome` is sealed:
- `Succeeded(boolean noop, Object applied)`: `applied` is the value actually set (a clamped volume), or `null` to
  use the frozen target;
- `Failed(Problem problem)`;
- `DroppedStale`;
- `Superseded(CommandId into)`;
- `Merged(CommandId into)`.

### The enqueue planner (pure)

`QueuePlanner.plan(List<QueuedCommand> queued, QueuedCommand n)` returns either a `Plan` (the new queued list plus
the outcomes to record) or `Full`. It has no side effects, so the queue commits a plan or a 429 with nothing to
undo. It's the main PIT target. The running command is not in `queued` and doesn't count toward the bound.

1. **Combine.** If the last queued command and N combine:
   - **`Merged(spec)`:** the last entry is replaced by one with the merged spec, **N's ID and client ID**, and the
     **earlier** `enqueuedAt`, so a burst can't stretch staleness. The earlier command's outcome is
     `Merged(into = N)`. The merged entry then plays N's part in step 2.
   - **`CancelOut`:** the last entry is removed. Both outcomes are `Succeeded(noop = true)`. Steps 2 and 3 are
     skipped, and the plan returns.
2. **Supersede.** Walk the queued commands from newest to oldest, below N (or the merged entry). Command E is
   superseded only if all of these hold:
   - E and N have the same family, and that family is present;
   - `N.covers(E)`;
   - **N doesn't depend on its own family.** This is the rule deferred from PR #3: a `group/toggle` never
     supersedes a `group`.
   - No command **still in the list** between E and N depends on that family.

   A superseded E is removed, gets `Superseded(into = N)`, and no longer counts as "between". The walk stops at
   the first command that depends on the family and is **not** superseded itself.
3. **Bound.** If a new entry is appended (not after `Merged` or `CancelOut`) and the list would then exceed 16,
   the result is `Full`: 429 `queue-full`, no outcomes, no events.

The queue holds its lock while it plans and commits. It records the plan's outcomes, recomputes `desired`, and
emits the `state` and `command` events.

### The queue and the worker

- `CommandQueues` holds a `ResourceQueue` for each registered `ResourceId`; 2b.1 lets `register` run after `start()`.
  - An unknown resource is a 404 `unknown-resource` rejection, and no queue is created on demand.
  - Before shutdown, enqueue answers 503 `shutting-down`.
- `ResourceQueue.runNext()` is synchronous, so unit tests call it directly:
  1. **Take the head** and set it as running, in one critical section under the queue lock. The running entry
     freezes `before` and the target `desired(before)`. `before` is the family's state **preceding** the head: the
     reported value with the settling value applied, if there is one. It excludes the head itself and every
     command queued after it. The family's folded `desired` already includes the head's own effect, so using it
     would make a single toggle from "off" compute "on" as `before` and send "off" (Codex, PR #14).
  2. If `staleAfter` has passed since `enqueuedAt`, record `DroppedStale`.
  3. Otherwise, call `executor.execute(command, context)` outside the lock. The MDC carries `client`, `command`
     and `resource` for its duration.
     - Any `Throwable` becomes `Failed(internal)` and is logged at ERROR with the stack trace.
     - An `InterruptedException` outside shutdown is treated the same way, and the loop continues.
  4. Record the outcome under the lock and update `desired` and settling.
- **The worker** is a loop over `runNext()`, started through a `ThreadFactory` seam: virtual threads in
  production, controlled in tests. One test proves the real loop.
- **`ExecutionContext`** gives:
  - the frozen `before` (never recomputed, so a toggle can't read its own result);
  - the resource ID and the clock;
  - a **deadline**, `runDeadline()`: a tick on the ticker, the command's start + `max-run` (default 30 s; as built
    in `RunningCommand`). Executors use it for timed lock and limiter waits, and fail the command when it passes. A busy coordinator or the Hue
    limiter then fails one command instead of tripping the watchdog.
- **Liveness, per queue (computed):**
  - the worker thread is alive;
  - the running command has run for less than `max-run` + 30 s;
  - if nothing is running, the head has waited for less than `max-run` + 30 s.

  A failing check reaches the watchdog only after 60 s more, so a halt needs a genuinely wedged queue.

### `desired` and settling

For each family, `desired` is a fold, in order, over the settling value, the running command's frozen target, and
the queued commands' `desired(before)`. `before` starts as the family's reported value
(`FamilyProjection.reported(state, family)`).

**Settling** keeps an accepted change visible until the device reports it. Hue reports about 1 s after the PUT
succeeds (spike B6), and a second toggle in that window would otherwise read the stale value.
- On `Succeeded`, the family's settling value becomes `applied`, or else the frozen target. It replaces any
  earlier settling value for that family.
- It clears in three cases:
  - when `FamilyProjection.settledBy(settling, reported)` says the report matches (the service decides "matches",
    so brightness rounding doesn't defeat it);
  - when `settle-timeout` (3 s) passes, which is a scheduled task that recomputes and emits;
  - when a later command that depends on the family succeeds. A volume-up after a settled set-volume clears it.
- A service can call `clearSettling(resourceId)` for cross-resource effects. hue-service calls it on every room and
  zone when `all-off` succeeds.
- On `Failed`, nothing settles.
- Known cost: an outside change (from the Hue app) is hidden for up to 3 s after one of ours. This is accepted and
  documented in PLAN §3.4.

### Outcome store and `Prefer: wait`

- `OutcomeStore` holds **final outcomes only**: a TTL ring of 10 minutes and 1,000 entries.
- `CommandQueues.status(id)` reports queued and running commands from the queues themselves, so a long wait can't
  expire them.
- **Merge chains are path-compressed.** When a command is merged or superseded, every earlier `into` that pointed
  at it is rewritten to point at the survivor, so a chain is always one hop.
- `await(id, Duration)` returns `CompletableFuture<CommandStatus>`:
  - it registers its waiter **before** checking for a final outcome, so no wake-up is lost, and it schedules the
    deadline **before** the waiter is visible to a wake, so a wake that finishes the waiter always finds the timer to
    cancel;
  - **It follows replacements** (PLAN §3.2, Codex on PR #14). If the awaited command is `Merged` or
    `Superseded`, the waiter moves to the survivor and keeps its original deadline. It completes only on a
    terminal outcome: `succeeded` (including `noop`), `failed` or `dropped_stale`. A `CancelOut` pair is terminal
    at once, because both commands are `succeeded` with `noop`. The response then reflects the survivor's
    outcome, with the original command's ID in the body. `merged` never reaches a `Prefer: wait` response.
    (2c changes this for `superseded`: the response reports the command's own `superseded` status with the
    survivor's final status, PLAN §3.2.)
  - It completes on that terminal outcome, or a `Scheduler` task completes it at the original deadline with the
    latest status of the command it is following;
  - 2c maps it to `DeferredResult`, so no request thread is parked.
- `PreferWait.parse(List<String> preferHeaders)`:
  - handles several headers, comma lists, case-insensitive tokens and quoted values;
  - `wait=0` means no wait, and the value is capped at 10 s;
  - anything invalid is ignored.

### Shutdown

`CommandQueues.shutdown(Duration drain)`:
1. Enqueue answers 503 `shutting-down`. `ServiceLifecycle.stop()` first stops new event streams (503
   `shutting-down` before a subscriber slot is taken), then everything below; it runs in the last phase, 1024
   phases before the web server's graceful shutdown.
2. Workers keep running until the queues are empty or the drain deadline (8 s) passes.
3. At the deadline, workers stop taking heads (checked under each queue's lock). Everything still queued becomes
   `DroppedStale`.
4. Workers are interrupted. A running command still running at the deadline is recorded `Abandoned` (it may have
   been applied), and its later result is ignored. Queued leftovers stay `DroppedStale`.
5. Workers are joined within **one shared 2 s budget** (`JOIN_BUDGET`), not a timeout per worker (Codex, PR
   #14), and the queue locks are taken within **one shared 1 s budget** (`ABORT_BUDGET`) for steps 3 and 4. A
   queue whose lock cannot be had in that time (a hook holds it for ever) is logged as stuck and its commands
   are settled without the lock (queued: `DroppedStale`, running: `Abandoned`), so no command is left without
   an outcome. Both waits go through an interrupt of the calling thread, which is put back at the end. An executor that
   ignores interruption can't hold shutdown: any worker still alive when the budget runs out is logged at WARN
   with its resource and abandoned. Virtual threads don't keep the JVM alive. Its command already has its
   `Abandoned` outcome from step 4, and its late result is ignored.

`shutdown` always returns within drain + 1 s + 2 s (lock budget, join budget), however many queues are stuck,
and never throws, so the caller's clean-up still runs. The whole stop fits inside compose's 20 s: 8 s of drain,
up to 1 s of lock waits, 2 s of joins, then the starter's clean-up and Spring's 5 s web phase.

Every one of these budgets (the drain, the lock waits of the abort and the joins) is a `Deadline` on one time source,
and the lock wait (`TrackedLock.tryLockThroughInterrupts`) and the join go round in 1 ms slices of real time (the drain
in 50 ms ones) and read that source between them, so the source alone decides when a budget ends. A lock wait ends
with one last `tryLock()`, so a lock freed just as the budget ran out is still taken. The public `CommandQueues`
constructors use the real monotonic source (not `deps.ticker()`, which a test may freeze); the package-private one
takes any, and the tests give it a `PolledTicker`, which counts its reads. A test moves it to the budget minus 1 ns,
waits for the shutdown thread to read it again (within 2 s, which a slice grown to a second would miss), checks the
shutdown is still waiting and in the right phase, then moves it 1 ns further and checks it ends: no shutdown test
asserts a real elapsed time. The starter's `SseSessions.closeAll` budget works the same way (`SseSessions(LongSupplier)`).

### 2b tests

All use `runNext()` and `ManualScheduler`; Awaitility only in the one real-worker test and the stress test.
- **Boundary tests:**
  - stale exactly at 5 s runs, and just over drops;
  - 16 queued is accepted and the 17th is 429;
  - settle exactly at 3 s;
  - TTL exactly at 10 minutes, and 1,000 outcomes;
  - the 8 s drain;
  - `max-run`.
- **Supersession, a test per PLAN §3.3 row:**
  - set volume over set volume;
  - `group(kitchen)`, favourite, `ungroup`: all three run;
  - `group`, then `ungroup`: the group is superseded;
  - **deferred case:** `group(default)`, then `group/toggle`: both run, and the toggle reads the group's target;
  - **not over-restricted:**
    - `toggle`, then `off`: the toggle is superseded;
    - `group/toggle`, then `ungroup`: the toggle is superseded;
    - `group`, `group/toggle`, `ungroup`: only the `ungroup` runs;
    - `toggle`, then `on`: both run;
  - Hue `off` covers `light` and scene recall;
  - a partial `light` never covers a recall, and covers only an earlier `light` whose fields it includes;
  - merge, then supersede: a merged `light` covers more than either part;
  - different families never supersede;
  - the running command is never touched.
- **Combining:**
  - a merge keeps N's ID and the earliest `enqueuedAt`;
  - `CancelOut` records two noop outcomes;
  - `CancelOut` removes a dependent toggle, and a later command then supersedes across the gap;
  - a merge into a full queue is accepted;
  - a 429 records no outcomes and emits no events.
- **Invariants:** each breach throws.
- **Run-time reads:**
  - **single toggle:** reported "off", one toggle queued and run, so the target is "on" (regression test for
    Codex's PR #14 finding);
  - two toggles queued: the first targets "on", the second "off";
  - commands queued after the head don't affect the head's `before`;
  - the frozen `before`: an event arriving while the toggle is running doesn't change its target;
  - an event arriving before the outcome is recorded doesn't change the settled value.
- **Settling:**
  - the second-toggle race, with no event yet, turns the lights off;
  - cleared by a match, by `settledBy` with rounding, by timeout (with a `state` event), and by a dependent
    relative success;
  - two families settle independently;
  - a failure after a settled success keeps the settling;
  - `clearSettling`;
  - `applied` overrides the target (a clamp).
- **Worker:**
  - an executor `Error` and a stray `InterruptedException` become `Failed(internal)`, and the loop continues;
  - the MDC is set during `execute` and cleared after.
- **Liveness:** a dead worker thread, an over-long running command, an over-long head with nothing running, and
  recovery.
- **Outcome store:**
  - path compression with a chain longer than 16;
  - `await` on a command that is merged and then superseded before the survivor succeeds: it completes with the
    survivor's success, at the survivor's time;
  - the same when the survivor fails, and when it goes stale;
  - the original deadline is kept across a replacement;
  - a `CancelOut` completes at once with `noop`;
  - `await` races (an outcome recorded between registering and checking);
  - deadline completion with `ManualScheduler`.
- **`PreferWait`:** each header form.
- **Shutdown:**
  - drains within the deadline, and leftovers become `DroppedStale`;
  - the interrupted running command gets `Abandoned`;
  - a head taken at the deadline is either run or dropped, never both;
  - **an executor that ignores interruption:** `shutdown` returns within drain + 1 s + 2 s, its command is
    `Abandoned`, and the WARN names the resource. The join budget is shared: two stuck workers still return
    within 2 s, not 4. So is the lock budget: four stuck queues cost 1 s, not 4.
  - **a queue lock held for ever:** every queued command ends `DroppedStale` and the running one `Abandoned`,
    an enqueue that was planning at the time is refused, and a late release of the lock settles nothing twice.
  - **an interrupted caller:** a briefly busy lock is waited out (the queue is not called stuck), a join is
    not cut short, and the interrupt flag is put back.
  - enqueue then answers 503.
- **Lock-order stress test:** see "Concurrency rules".
- **`AvailabilityCheck`** is not called under the queue lock: the test holds the lock from another thread and
  enqueues.

## 2b.1: platform amendments

Its own PR, after 2b and before 2c. It changes merged 2a and 2b code, so each item names the classes and the tests.
Source of each item: PLAN §11 question 10 and §3.

### Runtime `register`

Discovery adds rooms, zones and scenes after start, so queues can't be fixed at startup.
- `CommandQueues.register(ResourceId)` is allowed **after** `start()`: it creates the `ResourceQueue`, starts its
  worker at once through the `ThreadFactory` seam, and registers its liveness check. The checks in `register` that
  forbid a call after start go. Registering a resource twice still throws, and registering during or after shutdown
  throws `IllegalStateException`.
- **No deregistration in v1.** A resource that vanishes stays registered and the service marks it `gone: true`
  until the next restart (as built in steps 3 and 4).
- Classes: `CommandQueues`, `QueueWorker` (start on demand), `QueueLiveness` (a late queue joins the registry).
- Tests: register after start runs a command on the new worker; register during shutdown throws; shutdown drains and
  joins a late-registered queue within the same drain and 2 s budgets; the new queue appears in the liveness
  report; a concurrent register and enqueue; the existing duplicate and unknown-resource tests.

### `supersedeQueued`

The queues are per resource, so Hue's all-off on `bridge/home` can't reach a lighting command queued on a room
(PLAN §3.3).
- `CommandQueues.supersedeQueued(ResourceId resource, CommandFamily family, CommandId into)` takes **that queue's
  lock only**, removes the **queued** commands of the family that were **accepted before `into`** (never the running
  one, never one accepted after `into`), records `Superseded(into)` for each, recomputes `desired`, and emits the
  `state` and `command` events. It returns a `Sweep(int superseded, Optional<CommandId> runningBefore)`:
  `runningBefore` is the queue's **running** command when it is of the family and was accepted before `into`. The
  caller invokes it for one resource after another, so no two queue locks are ever held together and the lock
  order of "Concurrency rules" holds.
- **Already running.** A room's worker may take an older lighting command off its queue just before the sweep
  reaches it, and that command would then reach the bridge limiter after all-off and relight the room. So the sweep
  belongs to the all-off **executor**, at its start and before it takes the limiter (not to the enqueue path), and
  the executor then awaits every `runningBefore` through `OutcomeStore.await`, holding no lock and no limiter
  slot, for at most 10 s (logged if it gives up), and only then sends all-off. Those commands need only the limiter,
  which all-off doesn't hold, so this can't deadlock. 2b.1 provides `Sweep` and its `runningBefore`; the executor is
  step 3's.
- **Acceptance order.** A sweep runs after `into` is accepted, so without a cutoff it would also remove a room's
  `on` accepted in between, and a command accepted after all-off must run normally (PLAN §3.3). `CommandQueues`
  gives every accepted command a household-wide **acceptance sequence**, a `long` from one `AtomicLong`, taken
  inside the accepting queue's lock in the same critical section that inserts the command (merged and cancelled
  commands take one too). `QueuedCommand` carries it. `supersedeQueued` removes only commands whose sequence is
  below `into`'s. It finds `into`'s sequence the way status lookups find a command: queued or running in its own
  queue, else its `OutcomeStore` entry (which keeps the sequence) if it has already finished. An `into` found
  nowhere is `IllegalArgumentException`. A command with a lower sequence is already in its queue when the sweep takes that
  lock, because sequence and insertion happen under the same lock.
- Classes: `CommandQueues`, `ResourceQueue` (a method under the lock), `QueuedCommand` (the sequence),
  `OutcomeStore` (the survivor `into` is a command in another queue, so path compression and `await` must resolve
  it from the store, not the queue).
- Tests: queued commands of the family accepted before `into` are superseded and others kept; a command of the
  family accepted **after** `into` and before the sweep reaches its queue is kept and runs (deterministic, with the
  `ThreadFactory` seam holding the sweep); a running command of the family with a lower sequence is returned as
  `runningBefore` and one with a higher sequence is not; a concurrent test enqueues on rooms while sweeping and checks that
  exactly the lower sequences are superseded; the running command is untouched; an empty queue returns `Sweep(0, empty)`; an
  unknown resource or `into` is `IllegalArgumentException`, as in `enqueue`; `await` on a superseded command
  resolves; the lock-order stress test gains calls to `supersedeQueued` across queues, under its deadlock timeout.

### Problem types and `Problem` extensions

- `ProblemType` gains `device-error` (502), `device-timeout` (504) and `payload-too-large` (413); the 2a table
  grows by those rows. The 2c advice and PLAN §3.1 refer to them.
- `Problem.extensions` stays a `Map<String,String>`. `failedStep` is a string; `invalidMembers` is a comma-joined
  list of room keys. If step 4 needs a real array it widens the map here first.
- Classes: `ProblemType`, `Problems` (the command package's helper, if it names types), the codec's problem output
  and `event-envelope.schema.json` (the problem object's `type` and extensions).
- Tests: every new type's slug, status and URN; a golden `command` event with `failedStep`.

### `abandoned`

A running command at the shutdown deadline may have been applied, so `DroppedStale` is wrong for it.
- `Outcome` gains `Abandoned`; `CommandEventStatus` gains `ABANDONED` (`abandoned`); the codec, the schema's status
  enum and `CommandStatus` follow. Shutdown step 4 (above) records `Abandoned` for the running command instead of
  `DroppedStale`; queued commands left at the deadline stay `DroppedStale`. A late result is still ignored.
- Classes: `Outcome`, `CommandQueues` and `ResourceQueue` (shutdown), `OutcomeStore`, `CommandEventStatus`,
  `EventCodec`, the schema.
- Tests: the existing shutdown tests change their expectation for the running command; a late result after
  `Abandoned` is ignored; `await` on an abandoned command completes with `abandoned`; golden JSON and a schema check;
  a client that doesn't know the status is the schema test's tolerant-reader case.

### Client and times in `command` events

- `CommandEventData` gains optional `clientId`, `enqueuedAt`, `startedAt` and `finishedAt` (null when they don't
  apply: a command dropped before it started has no `startedAt`). `QueuedCommand` and `RunningCommand` already know
  the client and `enqueuedAt`; the running entry records `startedAt`; recording the outcome sets `finishedAt`.
  `OutcomeStore` keeps them in its entries, which 2c's `GET /v1/commands` listing needs.
- Classes: `CommandEventData`, `EventCodec` (field order after `problem`), `QueuedCommand`, `RunningCommand`,
  `OutcomeStore`, `CommandStatus`, and the schema (the four fields optional).
- Tests: golden JSON with and without the fields; times from the `ManualClock`; a merged command keeps the earlier
  `enqueuedAt`; the schema accepts both shapes.

### Gates and delivery

As for every step: `./mvnw clean verify`, `./mvnw -Ppit test-compile pitest:mutationCoverage`, a `changelog.d/`
entry, and the boundary tests PIT's `STRONGER` mutators need (the removed count, the optional fields). AGENTS.md's
"deliberate decisions" already hold the decisions this PR relies on.

## 2c: `platform-spring-boot-starter`

Package `org.gregochr.home.platform.web`, excluded from PIT, and covered by tests tagged `spring`.

**Dependencies:**
- `platform-core`;
- `spring-boot-starter-webmvc`. `spring-boot-starter-web` is deprecated in Boot 4.
- `spring-boot-starter-actuator`;
- `spring-boot-starter-jackson`;
- for tests, `spring-boot-starter-webmvc-test`.

Health types now live in `org.springframework.boot.health.contributor`.

### Two auto-configurations

Both are registered in `AutoConfiguration.imports`.
- **`HomePlatformWebAutoConfiguration`**, always on, with `@AutoConfiguration(before = {WebMvcAutoConfiguration.class, ErrorMvcAutoConfiguration.class})`:
  - problem JSON, the error controller and the filters;
  - the `LivenessRegistry` and its availability bridge;
  - the watchdog, with the `Halter` as `Runtime.getRuntime()::halt`, **on a thread of its own** (`home-watchdog`,
    `Watchdog.onOwnThread`), never on the shared scheduler: a timer task that blocks on a queue lock held for
    ever would otherwise starve the one thing that notices. `WatchdogLifecycle` cancels its handle, which ends
    the thread;
  - `Clock`, `Scheduler` and the `homeTicker` bean, all `@ConditionalOnMissingBean`.

  deck-adapter uses this one. It is also listed in
  `META-INF/spring/org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureWebMvc.imports`, so services'
  `@WebMvcTest` slices get the advice and filters.
- **`HomePlatformServiceAutoConfiguration`**, `@ConditionalOnBean(ServiceDescriptor.class)`:
  - the queues, outcome store, state store, event log and `/v1` controllers;
  - the lifecycle;
  - the ID `Supplier<UUID>`, a bean named `homeCommandIdSupplier` (`@ConditionalOnMissingBean(name = ...)`, so
    an unrelated `Supplier<UUID>` in a service can't switch it off).

  It injects `CommandExecutor` **without** a condition, so a service that forgets one fails at startup.

### Problem JSON

- **The advice extends `ResponseEntityExceptionHandler`.**
  - Its presence makes Boot's own `ProblemDetailsExceptionHandler` back off. That handler is
    `@ConditionalOnMissingBean(ResponseEntityExceptionHandler.class)`.
  - `spring.mvc.problemdetails.enabled` is left unset.
  - It overrides `handleExceptionInternal` (the funnel for every framework error) and
    `handleHttpMessageNotReadable` (to turn a body-limit overflow buried in the cause chain into 413). Bodies are
    `EventCodec.ProblemWire`, not Spring's `ProblemDetail`, so core's one wire shape serves REST and events.
  - It adds handlers for `CommandRejectedException`, and for `Exception` as 500 `internal`, with no message or
    trace.
- **Mapping:**
  - `NoResourceFoundException` and `NoHandlerFoundException` → `not-found`;
  - a type mismatch on `/v1/commands/{id}` (a malformed UUID) → `not-found`;
  - 405, 406 and 415 → their types.
- **An `ErrorController` for `/error`** renders problem JSON, so errors outside the DispatcherServlet aren't Boot's
  default `{timestamp,…}` body. It has one mapping per HTTP method (the container keeps the original method), because
  FindSecBugs flags a multi-method or unrestricted `@RequestMapping` as a CSRF risk.
- **Filters write problem JSON themselves** (`ProblemWriter`), through the Boot-built `JsonMapper` bean and the same
  `ProblemWire`, with `Content-Type: application/problem+json`.

### Filters

- **`OriginRejectingFilter`:**
  - registered on `/*` at `HIGHEST_PRECEDENCE`, for every dispatch type;
  - exempts exactly `/actuator/health` and `/actuator/health/*`, so everything else is denied by default (PLAN
    §3.5);
  - any `Origin` header, including `null`, gets 403 `forbidden-origin`;
  - a rejection is logged at WARN with the remote address and the reason, never the header's value.

  The preflight test targets a real `/v1` handler path. It proves the filter, because Boot configures no CORS by
  default.
- **`ClientIdFilter`:**
  - MDC `client` is `unknown` when absent, `invalid` when the value isn't `ResourceKey`-shaped, and cleared in
    `finally`;
  - it logs one line per request: method, path, status, client, **remote address** and duration (PLAN §3.5,
    "logged on every request"). A request that goes async (`Prefer: wait`, an event stream) is logged when its async
    dispatch finishes, so the status is the real one. `client` and `remote` are MDC fields, not repeated as
    key-values (ECS output rejects duplicate keys). The client id is a label, never an input to authorization.
- **The Host check** (in `OriginRejectingFilter`, same exemptions):
  - `Host` must be an IP literal, `localhost`, or a name in `home.allowed-hosts` (a starter property, default
    empty); anything else is 403 `forbidden-origin`. The port is ignored;
  - a single trailing dot is ignored on both the `Host` and the configured names (`localhost.` is `localhost`);
  - the check judges both the `Host` header and the server name the container derived from the request line, so an
    absolute-form request line naming another host is refused; an HTTP/1.0 request with no `Host` is judged on the
    server name alone;
  - a `home.allowed-hosts` entry with a port (or any colon) fails startup with a clear message: list the host name
    alone, the port is ignored;
  - the health exemption compares the raw request URI with three exact paths, so an encoded or dot-segment spelling
    (`/actuator/%68ealth`, `/v1/../actuator/health`) is not exempt;
  - it doesn't track addresses, so a DHCP change breaks nothing (PLAN §3.5).
- **`BodyLimitFilter`:** a request body over 16 KB, by `Content-Length` or counted while read, is 413
  `payload-too-large`. Multipart is off and the container's form cap is the same 16 KB, so a form body is bounded
  too; an overflow that escapes a filter (a chunked form `PUT` read by `FormContentFilter`) is mapped to 413 by the
  error controller. `members` (at most 32) and `limit` (capped at 200) are checked in controllers and the
  listing.

### Endpoints

- `GET /v1/state`: `{"service":"hue","resources":{"rooms/lounge":<state>,…}}`.
- `GET /v1/commands/{id}`: `{"commandId","command","status",…}`, with `status` one of `queued`, `running` or a
  final outcome. An unknown, expired or malformed ID is 404 `not-found`. It **honours `Prefer: wait`** with the same
  rules as a command response (table below), so a client can wait on a command it started earlier.
- `GET /v1/commands?resource=&client=&limit=`: the outcome buffer newest first, for the admin screens and debugging
  (PLAN §3.2), never a source of state. `limit` defaults to 50 and is capped at 200. It needs a read-only list
  method on `OutcomeStore` (`recent`, added in this PR along with `StateStore.snapshot()` and the public
  `EventCodec` wire records), built on the client and time fields added in 2b.1.
- `GET /v1/events`:
  - the subscriber limit is checked **before** an emitter is created, so the 503 is problem JSON even with
    `Accept: text/event-stream`;
  - `new SseEmitter(0L)`, which means no timeout. `new SseEmitter()` would fall back to the 30 s async default;
  - `Last-Event-ID` goes to `EventLog.subscribe`; the SSE `id` is `<epoch>-<seq>`;
  - **at most 8 subscribers per remote address**; the 9th is 503 `subscriber-limit`, checked with the global limit
    before an emitter is created, and the slot is released with the subscriber;
  - a heartbeat comment every 15 s goes through the subscriber's queue;
  - a send failure, completion or timeout releases the subscriber.
- **`CommandResponses`**, for service controllers:
  - `accepted(commandId)` (and `accepted(CommandStatus)`) returns 202 with `{"commandId","status":"…"}` and
    `Location`. `status` is the command's **real** status at that moment (`queued`, or `succeeded` with `noop` when a toggle pair cancelled out
    at enqueue), not always `queued`.
  - `respond(request, commandId)` applies `PreferWait`, using `DeferredResult`. A `merged` command follows to the
    survivor; a command **superseded by another** doesn't (PLAN §3.2):

    | Final status | Response |
    |---|---|
    | `succeeded` | 200 with `Preference-Applied: wait` |
    | `failed` | its problem, with `Preference-Applied: wait` |
    | `dropped_stale` | 409 `stale`, with `Preference-Applied: wait` |
    | `abandoned` | 503 `shutting-down`, with `Preference-Applied: wait` |
    | `superseded` | 200 with the original `status`, `intoCommandId` and the survivor's `finalStatus`, with `Preference-Applied: wait` |
    | wait timed out | 202 with `Location`, without `Preference-Applied` |

    The core `await` already follows to the survivor and supplies `finalStatus`; the `superseded` row's own
    `status` and `intoCommandId` come from `OutcomeStore.find(id)`, which returns the original command's outcome.
    No core change is needed.
  - **Retry-After and bodyless POSTs.** 429 and 503 problems carry `Retry-After` in seconds (1 for `queue-full` and
    `rate-limited`, 5 for the other 503 types). A `POST` command that takes an optional body is declared with no
    required body and no required `Content-Type`, so Companion's bodyless `POST` works (PLAN §3.1).

### Health

- **Liveness:** the `LivenessRegistry` bridge publishes `AvailabilityChangeEvent` with `LivenessState.BROKEN` or
  `CORRECT`, and Boot's built-in `livenessState` indicator reflects it. This needs no group configuration, so
  nothing breaks in an app without the bean.
- **Readiness:** Boot's default `ReadinessState`. It is `REFUSING_TRAFFIC` from the start of shutdown.
- **`devices`:** a contributor that is always UP, with detail from an optional `DeviceStatusProvider`. Health
  details stay at Boot's default, `never`. Device state is served by `/v1/state`, and health never shows device
  addresses on a LAN-reachable port.
- Exposure is Boot 4.1's default, `health` only. A test asserts nothing else is exposed.

### Environment defaults

An `EnvironmentPostProcessor`, registered in `spring.factories`, adds a lowest-precedence property source, so a
service can still override each value:

| Property | Value | Why |
|---|---|---|
| `spring.threads.virtual.enabled` | `true` | request threads |
| `spring.lifecycle.timeout-per-shutdown-phase` | `5s` | the whole stop fits in compose's 20 s |
| `spring.web.resources.add-mappings` | `false` | no static files; unknown paths become `NoHandlerFoundException` |
| `server.tomcat.connection-timeout` | `10s` | |
| `spring.servlet.multipart.enabled` | `false` | Tomcat's multipart parser reads the request itself and would bypass the body limit's counting stream |
| `server.tomcat.max-http-form-post-size` | `16KB` | the same cap, for form bodies the container parses itself; an overflow is answered 413 `payload-too-large` |
| `logging.structured.format.console` | `ecs` | JSON logs with the MDC keys (PLAN §9) |
| `management.endpoint.health.probes.enabled` | `true` | liveness and readiness are needed outside Kubernetes too (the Docker `HEALTHCHECK` uses them) |

### Lifecycle

Two `SmartLifecycle`s at phase `Integer.MAX_VALUE`: `WatchdogLifecycle` (the web auto-configuration, so deck-adapter
gets it too) and `ServiceLifecycle` (the service one, which starts the workers). They stop **before** the web
server's graceful-shutdown phase, in this order (`ServiceLifecycle` stops the watchdog itself):
1. stop the watchdog;
2. run the queue shutdown (8 s drain, plus at most 1 s of lock waits and 2 s of worker joins);
3. complete every `DeferredResult` with its latest status;
4. complete every emitter and release its subscriber.

Steps 3 and 4 run in a `finally`, so they happen even if step 2 fails or a worker is still alive.

Tomcat's graceful shutdown then has no open async requests to wait for. Boot 4.1 defaults to
`server.shutdown=graceful`, and it waits for every in-progress async request.

### Test application

`src/test/.../fixture/LampTestApplication` (a thin `@SpringBootApplication`), with its beans in `LampBeans`:
- a `lamps` kind with three commands: `on`, `toggle` and `brighten`;
- a scripted fake executor (`FakeLampExecutor`: hold at a gate, fail, or ignore interruption);
- `ManualTime` (manual clock and scheduler, recording halter) and `SpareLamps` (`s01` to `s16`, one queue per
  test) as `@TestConfiguration`s;
- `src/test/resources/spring.properties` sets `spring.test.context.cache.pause=never`: Spring 7 otherwise pauses
  (stops, then restarts) a cached context when tests switch contexts, and a service's lifecycle is one-way;
- it isn't shipped.

### 2c tests (tagged `spring`)

- **Auto-configuration**, with `WebApplicationContextRunner`:
  - the web configuration alone, with no `ServiceDescriptor`;
  - default beans present;
  - fail-fast without a `CommandExecutor`;
  - overrides for `Clock`, `Scheduler` and the ticker (the queues use the ticker given);
  - the watchdog ticks on `home-watchdog` while every thread of the shared scheduler is blocked.
- **Problems:** every type, with status and content type, and no trace. Unknown path, 405, 415, malformed UUID, and
  `/error`.
- **Origin:**
  - preflight and POST on a `/v1` handler, with a real `Origin` and with `Origin: null`;
  - no `Access-Control-*` headers;
  - `/actuator/health` and its probes are not filtered;
  - `/actuator/info` and others are filtered.
- **Client ID:** absent, valid and invalid; the MDC is cleared; the request log line, which includes the remote
  address.
- **Host check:** an IP literal (v4 and v6) and `localhost` pass, with and without a port; an allowed name passes;
  any other name is 403 `forbidden-origin`; health is exempt.
- **Body limit:** exactly 16 KB passes and one byte more is 413, by `Content-Length` and by a chunked stream.
- **`GET /v1/commands`:** newest first, filtered by resource and client, `limit` capped at 200.
- **New response rules:** a 202 for a toggle pair that cancelled out says `succeeded` with `noop`; every `Prefer:
  wait` row of the table, on the command endpoint and on `GET /v1/commands/{id}`; `Retry-After` on 429 and 503; a
  bodyless `POST` with no `Content-Type` reaches the fixture's `toggle`.
- **Golden JSON:** `/v1/state` and `/v1/commands/{id}`.
- **`Prefer: wait`:** success, failure, stale, timeout and capped values; an invalid value is ignored;
  `Location` stays on the 202.
- **SSE, with real-server tests at `RANDOM_PORT`:**
  - the snapshot first, then `seq` order;
  - resume inside the ring, and a snapshot outside it;
  - heartbeats, advancing the manual scheduler several times inside Awaitility;
  - the 33rd subscriber gets problem JSON, and so does the 9th from one address while others are admitted;
  - a client disconnect releases the slot;
  - with `spring.mvc.async.request-timeout=1s`, the stream is still open after 2 s (Awaitility `during`).
- **Shutdown, with a real server:** with an SSE client connected and a `Prefer: wait` in flight,
  `context.close()` returns within the phase timeout, and leftovers become `DroppedStale`. The same holds with the
  fixture's executor ignoring interruption: the SSE client and the waiting request are still completed.
- **Health:**
  - liveness goes DOWN when a registry check fails;
  - `devices` stays UP with a device offline;
  - readiness refuses traffic during shutdown;
  - only `health` is exposed.
- **ArchUnit:** the starter's allow-list (PLAN §2), and the test-only `Thread.sleep` ban.
- **PIT drift test:** PLAN §8's "drift test keeps those lists honest". This step introduces the first `spring` tag,
  so it lands here. It asserts that every test class using Spring test annotations is tagged `spring`.

## Changes in this PR, outside STEP-2.md

- **`docs/PLAN.md`:**
  - §2: platform-core's contents (seams, liveness, watchdog, codec, the test-fixtures jar).
  - §3.1: the problem types above, and the `urn:` type URIs.
  - §3.3:
    - the command attributes (family, depends-on, read at run time, staleness), with `playpause` as the example;
    - the supersession rules in full, including the deferred rule from PR #3;
    - combining, `CancelOut` limited to exact involutions, and the bound excluding the running command;
    - the execution deadline, and `max-run` as liveness only;
    - the shutdown outcome of the running command.
  - §3.4:
    - settling, and that `desired` can be non-null while `pendingCommandId` is null;
    - the JSON shapes;
    - the 3 s blind spot.
  - §3.5: the filter covers every path except health.
  - §6.2: the Hue limiter is a plain FIFO. Merging is the queue's combining and supersession, because a
    per-resource worker never gives the limiter two commands for one group.
  - §8: the test-fixtures jar, and the Dockerfile's `-DskipTests`.
  - §10: the step 2 split (now with 2b.1), and the moves to steps 3 and 5.
- **`AGENTS.md`**, under deliberate decisions:
  - `urn:` problem types resolve nowhere;
  - `max-run` never interrupts;
  - settling hides outside changes for up to 3 s;
  - the Hue limiter doesn't merge;
  - the starter's PIT `failWhenNoMutations=false`.

## Open points for later steps (recorded, not done here)

- **Step 3:**
  - Pin springdoc **3.2.0**. 3.2.1 is built on Boot 4.2.0, which upper-bound checks would reject.
  - Use `springdoc-openapi-starter-webmvc-api`, not `-ui`, enabled only in tests and the build, so the services
    expose nothing but `/v1` and health.
  - Note that a merged Hue command keeps the earlier `enqueuedAt`, so its 429 retry budget is shorter.
- **Step 5:** confirm that Companion's Generic HTTP module sends no `Origin` header. If it does, every button gets
  403, and the filter needs a narrow, documented exception. Also confirm that its `Host` passes the Host check and
  that a bodyless `POST` carries no `Content-Type`.

## Delivery

- Each PR is built by Sonnet in a worktree, from this file, with the PLAN sections it names.
- Gates: `./mvnw clean verify`, `./mvnw -Ppit test-compile pitest:mutationCoverage`, and the linters for anything
  touched.
- Each PR adds a `changelog.d/` entry.
- Opus reviews each diff read-only before the PR opens, then CI, Codex 👍 on the exact head commit, and a
  squash-merge.

## Review log

### API review (2026-12-05: six lenses and a refuter)

PLAN §11 question 10 has the decisions. For step 2 it added **2b.1** (runtime `register`, `supersedeQueued`, three
problem types, `abandoned`, client and time fields) and extended 2c with the Host check, the body limit, the
per-address SSE cap, the `GET /v1/commands` listing, `Prefer: wait` on `GET /v1/commands/{id}` and for supersession,
the real status in a 202, `Retry-After`, bodyless `POST`s and the remote address in the request log. Rejected there
and not built: idempotency keys, a distinct problem for an old-epoch command id, and a command-less service.

### Codex on PR #14

- **The head's `before`** is the state preceding it (reported plus settling), not the folded `desired`, which
  already includes the head's own effect. There is a single-toggle regression test.
- **`Prefer: wait` follows merges and supersessions** to the survivor's terminal outcome, keeping the original
  deadline.
- **Shutdown joins workers within one shared 2 s budget,** and the starter's clean-up runs in a `finally`, so an
  executor that ignores interruption can't stop responses and event streams from being completed.

### v1 → v2 (three lenses, 2026-12-05)

- **Queue semantics:**
  - the lock-order deadlock between queue and state store;
  - service hooks running under the queue lock;
  - a toggle's target recomputed from live events, now frozen at start;
  - settled values that never equal reported (`applied` and `settledBy`);
  - `playpause` not expressible (staleness separated from run-time reads);
  - watchdog false halts under load (execution deadline);
  - dead workers invisible to liveness;
  - shutdown outcome of the running command;
  - §6.2's merging impossible as written;
  - merge chains over the hop limit (path compression);
  - `CancelOut` for non-involutions;
  - ambiguous enqueue steps (now a pure planner);
  - outcome store evicting queued commands;
  - an atomic head take;
  - lost `await` wake-ups.
- **Boot 4.1 feasibility:**
  - graceful shutdown hanging on SSE;
  - Boot's problem handler winning over a plain advice;
  - missing problem types;
  - filter and error-page responses not being problem JSON;
  - an invalid `/v1/**` filter pattern;
  - `SseEmitter`'s implicit 30 s timeout, and the write-lock stall;
  - `@WebMvcTest` slices not loading the starter;
  - health groups, `show-details` and probes defaults;
  - the deprecated `spring-boot-starter-web`;
  - explicit wire shapes;
  - networknt 3.x is Jackson 3, so pin 3.0.6;
  - `Prefer: wait` blocking request threads;
  - MDC on worker threads;
  - `add-mappings`;
  - springdoc pins for step 3;
  - Companion's `Origin` header.
- **Proportionality and gates:**
  - PIT failing on a module with no mutable classes;
  - the free-running worker making tests flaky (`runNext()`);
  - Checkstyle risk in enqueue (the planner);
  - `Prefer: wait` untestable with a manual clock (a future plus the scheduler);
  - the uncoverable `Halter`;
  - the test-jar breaking the Docker build;
  - unspecified JSON shapes;
  - environment defaults needing an `EnvironmentPostProcessor`;
  - one auto-configuration being both silent and needed;
  - 2a being too large (now three PRs);
  - JSON logging and the request log line;
  - boundary tests for every threshold;
  - the Spring-test tagging drift test;
  - identity parsing cut;
  - readiness;
  - computed liveness;
  - `PreferWait` moved into core;
  - the coupling between the manual clock and scheduler.
