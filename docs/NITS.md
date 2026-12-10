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

- [ ] `DeviceTextTest`: say in a comment that the differential test against the old implementation proves
  equivalence and the timeout test proves linearity (or count the work done instead of timing it).
- [ ] `TickerTest`: the name of the system-ticker test claims it "is nanoTime"; it only checks it never runs back.
- [ ] `StuckLockTest` uses a fully qualified `java.util.concurrent.atomic.AtomicBoolean`; import it.

### Step 3d (operations)

- [ ] `image.yml`: the skipped `publish` and `build` jobs show their names unexpanded (`Publish — ${{ matrix.module
  }}`) in the checks list. Cosmetic: give each a static name when skipped, or accept it.

### Docs

- [ ] Older lines in `docs/PLAN.md` and `AGENTS.md` are longer than 120 columns (outside tables and code blocks).
  Reflow them.

## Done

(Items move here with the sweep PR that fixed or closed them.)

### H2b (behaviour items fixed ahead of the sweep)

- [x] `Subscriber.checkStall` read two volatiles. The start tick is now one `long` (`Long.MIN_VALUE` between
  deliveries), read once, after the ticker. (H2b)
- [x] The public six-argument `QueuedCommand` constructor, with `enqueuedTick` 0, is gone; the five-argument one
  says in its Javadoc that only `accepted(...)` gives a command its sequence and tick. (H2b)
- [x] A renewing entry that `sync` drops with release, or that shutdown unsubscribes, had its renewal's late grant
  of the same SID unsubscribed again (a 412). The book now notes the released SID and the stale renewal skips it. (H2b)
- [x] A held first event could reach the lane after the first event that followed the adoption. The hold is now made
  under the book's lock with the delivery decision, so the adoption queues it first. (H2b)
- [x] `Anchors.of` moved the anchor from read-only paths. They call `Anchors.peek`. (H2b)
- [x] `HouseholdFinder.find` listed one speaker found at two addresses twice. It keeps one entry per speaker id: the
  SSDP address, else the first probed. (H2b)
- [x] The `Reconciler` says in its INFO log that it is reconnecting the event stream. (H2b)
- [x] `SnapshotRunner.unreadable` uses `Catalogue.lightByHueId`. (H2b)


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
