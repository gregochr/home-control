# Nit ledger

Nits found in review that don't block a merge. Every one is fixed in the **nit sweep**, the last step before v1
is tagged (`docs/PLAN.md` §10, step 7a). Must-fix and should-fix findings are never parked here: they are fixed
before the PR that raised them merges.

## The rule (owner, 2026-12-07)

- **What counts as a nit:** a finding a reviewer (Opus, Codex, or a review subagent) rates "nit". Examples:
  cosmetic naming, a log line, a test that is weaker than its name, an equivalent mutant, a comment that is out of
  date. Anything that can lose state, leak an identifier, or flake a build is never a nit.
- **When one is found:** add it here, in the same PR, under its step, with where it is and what to do. Don't fix
  it in that PR unless it is already fixed by a should-fix in the same round.
- **The sweep:** one PR (or a few small ones) after step 7. It is built and reviewed like any other change. Each
  item is either fixed and ticked, or closed with a written reason (for example "equivalent mutant"). Nothing is
  silently dropped.
- Nits found after the sweep go into the next sweep, which runs before the next release tag.

## Open

Nothing is open. Everything the 7a sweep and the owner's decisions of 2026-12-15 left is under "Done".

### Step 9 (9b1)

- [ ] The platform's event envelope schema (`event-envelope.schema.json`) and the OpenAPI ramp schema hard-code a
  value range of 0 to 100 and Hue's colour temperature range (153 to 500) for every service. A future heating ramp
  (degrees) would need per-service ranges, declared by the service. Not needed until a third service has ramps.

## Done

(Items move here with the sweep PR that fixed or closed them.)

### Fixed after the 7a sweep (2026-12-15)

- [x] 4m: `HouseholdFinder` has one constructor, and an explicit `PlayerCheck` (`NONE`, or `asking(function)`) in place
  of a null `playerOf` read as a flag. The service builds it through `HouseholdFinder.overTcp`; the tests build it
  through `FinderBuilder` (`PlayerCheckTest`, `HouseholdFinderChecksTest` for the no-check and the check paths).
- [x] 4d: a miss asks the favourites cache for a re-read at most once per 30 s (`FavouritesCache.requestOnMiss`,
  `MISS_INTERVAL`, on the monotonic ticker); events and the poll still refresh at once
  (`FavouritesCacheMissLimitTest`, on a manual clock: the first miss reads, 29.999 s later it does not, 30 s later it
  does, an event is unaffected). `docs/API.md` says so.
- [x] 4d: the committed `openapi.json` of both services types every command's request body and the `reported` and
  `desired` state of every kind of resource (`ApiSummaries` now carries `BodySpec`s and `StateSpec`s; `StateWire`'s
  two members are `anyOf` their schemas). The wire is unchanged.
- [x] 4d: a play's lock-wait timeout names the room and, for a favourite, the favourite (`PlayRunner.run`;
  `ExecutorDeadlineTest`).

### Owner decisions on the 7a leftovers (2026-12-15)

- [x] 8d: art bytes are copied more than needed on the way through (`Exchange.Answered` clones in its constructor and
  accessor in platform-core, and again in `ArtRelay.Answer.Image`). Each copy is under 1 MiB and four are in flight at
  most; remove them when `Exchange` gets a read-only view of its bytes. Left open in 7a: `Exchange` has no read-only
  view yet, and adding one changes the platform-core API (a design call, not a tidy-up).
  Closed by the owner, 2026-12-15: the copies are the defensive copies SpotBugs asks for, bounded at about
  12 MiB of short-lived memory, and a read-only view would change platform-core's API for no visible gain.

### H2b (behaviour items fixed ahead of the sweep)

- [x] `Subscriber.checkStall` read two volatiles. The start tick is now one `long` (`Long.MIN_VALUE` between
  deliveries), read once, after the ticker. (H2b)
- [x] The public six-argument `QueuedCommand` constructor, with `enqueuedTick` 0, is gone; the five-argument one
  says in its Javadoc that only `accepted(...)` gives a command its sequence and tick. (H2b)
- [x] A renewing entry that `sync` drops with release, or that shutdown unsubscribes, has its renewal's late grant
  of the same SID unsubscribed again, and the speaker answers 412. Kept as the safety net for the first UNSUBSCRIBE
  failing; the 412 is expected and is now logged at DEBUG. A skip was tried and dropped: it needed bookkeeping that
  could itself leave a SID leased. (H2b)
- [x] A held first event could reach the lane after the first event that followed the adoption. The hold is now made
  under the book's lock with the delivery decision, so the adoption queues it first. (H2b)
- [x] `Anchors.of` moved the anchor from read-only paths. They call `Anchors.peek`. (H2b)
- [x] `HouseholdFinder.find` listed one speaker found at two addresses twice. It keeps one entry per speaker id: the
  SSDP address, else the first probed. (H2b)
- [x] The `Reconciler` says in its INFO log that it is reconnecting the event stream. (H2b)
- [x] `SnapshotRunner.unreadable` uses `Catalogue.lightByHueId`. (H2b)

### H2a (the behaviour items, this PR)

- [x] `SonosSettings`: a per-room cap with no value failed with a `NullPointerException` that did not name the key.
  It now fails in `SonosProperties.settings()` naming `sonos.max-volume-per-room.<room>`.
- [x] `SonosApiErrorsTest` (no body, not JSON): checked only the status. They, and every other API error test in
  sonos-service and hue-service that checked only a status, now assert `application/problem+json` and the problem
  type (`problem(...)` in each `*ApiTestBase`). The `/actuator` 404 tests are left: those are Spring Boot's own
  disabled-endpoint 404s, not the platform's problem responses.
- [x] `RoomStates.refresh`: the new room's state is published before the catalogue is made visible
  (`RoomStatesPublishOrderTest`).
- [x] Shutdown step 1 before step 2 is tested (`ShutdownOrderTest`).
- [x] `PutBodies` line 29: three PIT survivors on the `case RecallSpec _, SnapshotSpec _, RestoreSpec _` arm. They
  are equivalent mutants: javac compiles the shared arm to a type switch whose cases 5 to 7 all jump to a chain of
  three `instanceof` tests (`ifeq` to the next test, `goto` the body), and the type switch has already established
  that the value is one of the three, so making any `ifeq` fall through reaches the same body. The `bipush 8; goto`
  path after the chain is dead. Closed as equivalent.
- [x] `AllOffRunner` lines 103 and 110: no survivors on main (killed by #71); the class is at 100%.
- [x] `catalogue` package PIT survivors: all killed (`CatalogueDetailsTest`); the package is at 100% apart from the
  equivalent `PutBodies` mutants above.


### Step 4 (4d)

Ticked after checking each against the code on 2026-12-15 (the 7a block below closed most of them; this block was
left unticked).

- [x] `PlayWrites` and `GroupRunner` each build the "unknown member or target" outcome with
  `DeviceOutcomes.unknown`, with the wording that fits each. Already fixed (7a).
- [x] `SonosCommands.members` looks each member up once (`rooms.findOptional`) and checks the found rooms for
  offline. Already fixed (7a).
- [x] A malformed or unknown favourite alias asks for a re-read at most once per 30 s. Fixed in the PR above.
- [x] The AirPlay source is tested for stream, group, ungroup and the volume step (`ExecutorAirPlayTest`) and for
  favourites (`ExecutorPlayTest`). Already fixed (7a).
- [x] The OpenAPI request bodies are typed. Fixed in the PR above.
- [x] `ExecutorPlayTest`: the slow-write test is `aJoinThatTakesSixSecondsOfManualTimeIsFollowedByThePlay`, named for
  what it proves. Already fixed (7a).
- [x] A lock-wait timeout of a play names the room and the favourite. Fixed in the PR above.
- [x] `FakeSonos.regroup` is `Topologies.moved`, which other tests use too. Already fixed (7a).

### 7a (nit sweep)

- [x] `HueIds` (3, #37): kept on purpose. It is the one place that owns the `"hue:"` prefix, and 59 call sites read
  better than repeating `DeviceIds.of("hue:", …)`. Closed as decided.
- [x] `HouseholdLocks` test hooks: already narrowed. The queue state is read through the package-private
  `HouseholdLocksProbe`, made by `HouseholdLocks.probe()`. Stale, already fixed (H6c).
- [x] `DeviceTextTest`: a comment says the differential test proves equivalence and the timeout test proves
  linearity.
- [x] `TickerTest`: the system-ticker test is now named for what it checks (never runs back, reads between two
  `System.nanoTime()` readings).
- [x] `StuckLockTest`: imports `AtomicBoolean`.
- [x] `image.yml`: skipped matrix jobs show their names unexpanded because GitHub names a job before the matrix
  expands; the checks list is cosmetic and the names are right whenever the jobs run. Accepted.
- [x] `TestRules.noParking` exempting its package by name: no consumer module declares a package of that name, and
  the architecture tests would show one. Accepted; revisit if one ever does.
- [x] Long lines in `docs/PLAN.md` and `AGENTS.md` reflowed to 120 columns (tables and code blocks left alone).
- [x] `LinkSettings.mdnsChannels` is an `Optional<MdnsChannelSource>`, empty when mDNS is off.
- [x] `PlayWrites` and `GroupRunner` "unknown member or target" outcome: both already build it with
  `DeviceOutcomes.unknown`, with the wording that fits each. Stale, already fixed.
- [x] `SonosCommands.members` looks each member up once and checks the found rooms for offline.
- [x] The AirPlay source is now tested for stream, group, ungroup and the volume step as well as favourites
  (`ExecutorPlayTest`).
- [x] `ExecutorPlayTest`: the slow-write test is renamed `aJoinThatTakesSixSecondsOfManualTimeIsFollowedByThePlay`,
  which says what it proves.
- [x] `FakeSonos.regroup`: already `Topologies.moved`, used by the other tests too. Stale, already fixed.
- [x] `KeyResolver` and `CatalogueDiff` (sonos `room`) near-duplicate hue's key and diff logic. (4c) Moved to the
  H5 decision list as D11 (`docs/H5-REVIEW.md`), so it is no longer a nit.
