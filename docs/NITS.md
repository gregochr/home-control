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

### Step 3 (hue-service)

- [ ] `HueIds` is kept as a thin wrapper over `DeviceIds.of("hue:", …)` (4.0, #37). Decide whether to inline it at
  its call sites.

#### H3 (hue-service hardening)

- [ ] The `Reconciler`'s INFO line should say that it is reconnecting.
- [ ] `SnapshotRunner.unreadable` builds a key map instead of using a `Catalogue` lookup.

### Step 4 (sonos-service)

- [ ] `KeyResolver` and `CatalogueDiff` (sonos `room`) near-duplicate hue's key and diff logic. Promote the shared
  part to `platform-core` once a third service needs it. (4c)
- [ ] `HouseholdLocks` carries test-only queue hooks (`hasQueuedThread`, `getQueueLength`) so lock tests wait without
  sleeping. Consider a narrower test seam. (4c)

### H3 (platform-core hardening, #63)

- [ ] `Subscriber.checkStall` reads two volatiles (last-progress tick and a flag); use one `long` with a sentinel
  so the check is a single read.
- [ ] The public six-argument `QueuedCommand` constructor sets `enqueuedTick` to 0; it is only right until
  `accepted(...)` runs. Make it package-private or require the tick.
- [ ] `DeviceTextTest`: say in a comment that the differential test against the old implementation proves
  equivalence and the timeout test proves linearity (or count the work done instead of timing it).
- [ ] `TickerTest`: the name of the system-ticker test claims it "is nanoTime"; it only checks it never runs back.
- [ ] `StuckLockTest` uses a fully qualified `java.util.concurrent.atomic.AtomicBoolean`; import it.

### H3 (link hardening review)

- [ ] A `Renewing` entry that `sync` drops with release sends an UNSUBSCRIBE of the live SID, and the renewal's own
  late grant of the same SID is unsubscribed again (a stale-generation result): the second is a harmless 412 from
  the speaker. Comment it in `SubscriptionManager.drop`.
- [ ] After a held seq-0 event is offered on adopt, the first event of the new SID can reach the lane before it
  (an out-of-order first event). The full read the adopt requests covers it.
- [ ] `Anchors.of` changes the current anchor even when called from a read-only path (`LinkCore.anchorId`,
  `Recovery.sweepKeys`); it converges at the next resync. Say so in its Javadoc.
- [ ] `HouseholdFinder.find` merges the SSDP and probed results by record equality, so one speaker found at two
  addresses appears twice (harmless: households are compared by id).

### Step 3d (operations)

- [ ] `image.yml`: the skipped `publish` and `build` jobs show their names unexpanded (`Publish — ${{ matrix.module
  }}`) in the checks list. Cosmetic: give each a static name when skipped, or accept it.

### Docs

- [ ] Older lines in `docs/PLAN.md` and `AGENTS.md` are longer than 120 columns (outside tables and code blocks).
  Reflow them.

## Done

(Items move here with the sweep PR that fixed or closed them.)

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

- [ ] `PlayWrites` and `GroupRunner` each build the same "unknown member or target" outcome with their own wording;
  one helper in `DeviceOutcomes` would keep them in step.
- [ ] `SonosCommands.members` looks each member up twice (once to find the unknown ones, once for the offline
  check); one pass would do.
- [ ] A malformed or unknown favourite alias asks the favourites cache for a re-read: coalesced, but not
  rate-limited.
- [ ] The AirPlay test covers only favourites; group, stream, ungroup and the volume step are untested against an
  AirPlay source.
- [ ] The OpenAPI request bodies of the new endpoints are `JsonNode` with no field schemas (as the existing ones).
- [ ] `ExecutorPlayTest.aWriteSlowerThanFiveSecondsStillTakesTheCoordinatorAndPlays` cannot fail on the thing it
  names: C under T write ignores the deadline.
- [ ] A lock-wait timeout of a play does not name the room or the favourite (it is raised before the runner can add
  context).
- [ ] `FakeSonos.regroup` rebuilds a topology by hand; `Topologies` could own that so other tests reuse it.
