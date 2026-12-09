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

- [ ] `PutBodies` line 29: three PIT survivors on the `case RecallSpec _, SnapshotSpec _, RestoreSpec _` arm.
  They look like equivalent mutants in compiler-generated switch code. Confirm, then close with that reason or
  kill them. (#36)
- [ ] `AllOffRunner` lines 103 and 110: two PIT survivors on branches that only change a WARN log line. Kill them
  with log capture. (#36)
- [ ] `catalogue` package PIT survivors: `CatalogueBuilder` 8, `StateProjector` 5, `Catalogue` 1, `CatalogueBody` 6,
  and 1 `CatalogueBody` mutant with no coverage. (#36)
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

### Step 4 (4c review round 1)

- [ ] `SonosSettings` line 154: a null per-room cap gives an NPE that does not name the key.
- [ ] `SonosApiErrorsTest` (no-body and not-JSON 400 tests): they check only the status, not the problem+json type.
- [ ] `RoomStates.refresh`: the catalogue is published before the new room's `RoomState`, so there is a
  microsecond 503 window.
- [ ] Shutdown step 1 (the link stops scheduling) before step 2 (the queues drain) is untested.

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

- [ ] `SubscriptionManager.activate` starts the lease when our response is processed, slightly after the speaker
  started counting it (pre-existing). The 20% renewal margin absorbs it; start the lease from the moment the SUBSCRIBE
  was sent if it ever matters.

### Step 3d (operations)

- [ ] `image.yml`: the skipped `publish` and `build` jobs show their names unexpanded (`Publish — ${{ matrix.module
  }}`) in the checks list. Cosmetic: give each a static name when skipped, or accept it.

### Docs

- [ ] Older lines in `docs/PLAN.md` and `AGENTS.md` are longer than 120 columns (outside tables and code blocks).
  Reflow them.

## Done

(Items move here with the sweep PR that fixed or closed them.)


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
