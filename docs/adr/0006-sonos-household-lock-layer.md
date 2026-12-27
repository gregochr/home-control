# ADR-0006: The Sonos lock layer: topology, coordinator and volume locks

## Status

Accepted, 2026-12-05, by planning (`docs/PLAN.md` §3.3). The per-coordinator lock came from Codex's review of
PR #3; the per-group volume lock from the API review of 2026-12-05; the fair lock, the lock levels and the
correction about readers behind a queued writer from STEP-4 (2026-12-07); the callback-shaped API in the 4c build
(2026-12-07, SonarCloud S2222).

Notes: `HouseholdLocks` matches: a fair `ReentrantReadWriteLock`, fair per-coordinator `ReentrantLock`s for C and V,
timed `tryLock(timeout)` only, `underTopologyRead`, `underTopologyWrite`, `underCoordinator`, `underVolume` and
`writeThenRead`. The write-lock users (group, ungroup, `group/toggle`, a play with `members` or `volume`) are step
4d and not built yet; `writeThenRead` exists but nothing calls it.

Note, 2026-12-26: a play of a music service's item ([ADR-0040](0040-an-item-is-provider-type-and-id.md)) goes
wherever a favourite or stream play is named below.

## Context

Sonos rooms are grouped, and a group's transport lives on its coordinator. Commands for two rooms of one group run
on two different per-resource queues (ADR-0005), so the platform's ordering does not cover them. Several commands
are multi-call sequences (a favourite through the queue is `AddURIToQueue`, `SetAVTransportURI`, `Seek`, `Play`);
two of them interleaved on one coordinator would play the wrong thing. A regroup changes who the coordinator is
under everyone's feet. Two group-volume commands on two rooms of one group could interleave and leave mixed
volumes. And someone can regroup in the Sonos app at any time.

## Decision

One `HouseholdLocks` per household, owned by the executor (never the platform):
- **T**, the topology lock, a **fair** read/write lock. Group, ungroup and a play with `members` take it in write
  mode only for a fresh `GetZoneGroupState`, the regroup and the re-read. Every other command that acts through a
  coordinator takes it in read mode while it resolves the coordinator (at run time, never at enqueue) and calls.
- **C(p)**, a lock per coordinator, held for each **whole** transport sequence (play, pause, `playpause`, next,
  previous, favourite, stream).
- **V(p)**, a separate lock per coordinator, for every volume write: one call for a room-local set or step, the
  whole sequence for `group-volume`. A nudge never waits behind a transport sequence.
- **Rules**, enforced in code with a per-thread record: T first; never upgrade read to write; downgrade only (a play
  with `members` takes C under T write, then downgrades, so no reader reaches the coordinator between the regroup
  and the play); never C and V together, never two of either; strictly increasing levels down to the platform's
  locks; every wait timed against the command's deadline, never a barging `tryLock()`; a relative command waits at
  most 5 s for locks before its first device call, then fails `device-timeout` with `reason: lock-wait`; link
  threads (NOTIFY, renewals, probe) take none of T, C or V.
- **Callback-shaped API**: a lock is taken, a body runs and the lock is released in one method, so no lock handle
  escapes.
- **The coordinator changed underneath**: any refusal at a transport or play step is followed, still under T read,
  by one direct topology re-read and, if the coordinator changed, one retry on the new one.

## Options considered

- **T, C and V with enforced rules (chosen).** Our own writers never interleave, volume and transport don't block
  each other, and a deadlock is impossible by the level argument (STEP-4) and bounded by timeouts if the argument is
  wrong. Cost: the riskiest code in step 4, and readers queue behind a waiting writer.
- **One household mutex.** Simple and safe, but a volume nudge would wait behind every play and regroup.
- **Topology read lock only** (plan v2). Let two rooms' multi-call sequences interleave on one coordinator (Codex,
  PR #3).
- **An unfair lock, or letting nudges skip T**, to avoid waiting behind a queued writer. Rejected: writers could
  starve, and a volume write could land inside a play's volume step.
- **Per-room locks only.** Does not order commands that share a coordinator.

## Consequences

- Good: lock misuse fails a test with `IllegalStateException` rather than deadlocking one day.
- Bad: with any read/write lock, a reader arriving after a queued writer waits for it, so a nudge can wait for the
  rest of a play plus a regroup (bounded by call deadlines and the 5 s budget). PLAN §3.3 was corrected to say so.
- Bad: the locks order only this service's writers; outside regrouping is handled by one retry, not prevented.
- Bad: the C and V maps never shrink (bounded by players ever seen). `HouseholdLocks` carries test-only queue
  hooks (`docs/NITS.md`).
- Risk accepted: how long T write is held across a play is measured only in the step 4e hardware session.

## Related

- `docs/PLAN.md` §3.3 ("Sonos topology lock", "Per-coordinator lock", "Per-group volume lock"), §5.4a;
  `docs/STEP-4.md` 4c ("The lock layer", "Decided in the build"), "Interpretation choices" 1, 2, 10 and 17.
- `AGENTS.md` review focus 1 and the Sonos deliberate decisions.
- ADR-0005, ADR-0010.
