# ADR-0005: Asynchronous commands on bounded per-resource queues

## Status

Accepted, 2026-12-05, by planning (`docs/PLAN.md` §3.3; `docs/STEP-2.md` 2b and 2b.1). Supersession by family came
from Codex's review of PR #3; the dependency and "covers" rules from the same review; `supersedeQueued` and the
acceptance sequence from the API review of 2026-12-05 (owner default O13).

Notes: matches the code (`QueuePlanner.MAX_QUEUED = 16`, `QueueConfig.DEFAULT` with a 30 s `max-run` and 3 s
settling, `CommandQueues.supersedeQueued`). The execution deadline is the command's **start** plus `max-run`
(`RunningCommand`); STEP-2's "enqueue start + max-run" wording reads as if it were measured from enqueue.

Note, 2026-12-26: a play of a music service's item ([ADR-0040](0040-an-item-is-provider-type-and-id.md)) goes
wherever a favourite or stream play is named below.

## Context

Device commands must run in order for each resource (play then pause must not swap), but a burst of presses
should not replay against a device that has just come back, and a stale intent should not land after a newer one.
Devices impose their own ordering needs (ADR-0006, ADR-0007), which the platform should not know about. The queue
design must also be safe under concurrent enqueues, device reports and timers, and testable with no real waiting.

## Decision

- **One bounded queue per resource**, worked by one virtual thread, so commands for a resource run one at a time
  in acceptance order. At most 16 queued (the running one excluded); a full queue is 429 with no outcome left
  behind. Unknown resources are 404; no queue is created on demand.
- **Each command type declares a `CommandSpec`**: its family (the part of state it replaces wholesale), the
  families it depends on, whether it reads at run time, whether and when it goes stale, and pure `covers` and
  `combineWith` hooks.
- **Enqueue is planned by a pure function**: combine only with the adjacent queued command (volume steps merge,
  keeping the earlier enqueue time; an exact no-op pair cancels, both `succeeded` with `noop`), then supersede
  earlier queued commands of the **same family** that the new one covers, unless something queued between them
  depends on that family or the new command depends on its own family. Nothing touches the running command.
- **Staleness**: relative commands (transport, volume steps, favourites, streams) are `dropped_stale` if not started
  within 5 s of enqueue; desired-state commands never go stale.
- **Cross-queue supersession** (`supersedeQueued`) lets an executor sweep one family on another resource, by a
  household-wide acceptance sequence, one queue lock at a time; it reports a running older command so the caller
  can wait for it (at most 10 s, holding no lock). Hue's all-off and Sonos's group volume use it.
- **Device locks belong to executors**, never the platform. Every command gets a deadline (`max-run`, 30 s) for its
  own timed waits; `max-run` is a liveness signal only, and nothing interrupts a running command.
- Shutdown stops accepting (503), drains for 8 s, records `dropped_stale` for the rest and `abandoned` for a
  command still running.

## Options considered

- **Per-resource queues with family rules (chosen).** Order where it matters, merging and supersession where they
  help, and parallelism across resources. Cost: the most intricate code in the platform; every rule needed a
  review round to get right (the dependency rule, partial `light` updates, the acceptance cutoff).
- **One global queue per service.** Trivially ordered, but a slow speaker blocks every room.
- **Supersede per resource rather than per family.** Simpler, but a set volume would silently discard a queued
  group change (Codex, PR #3).
- **Run commands directly on request threads.** No queue logic, but blocking device calls on request threads, no
  ordering between concurrent requests, and nothing to merge.
- **Interrupting overdue commands.** Would bound run time hard, but an interrupted device call can leave a device
  half-changed; deadlines on each wait are used instead.

## Consequences

- Good: bursts are cheap (merged or superseded before they reach a device), and a recovered speaker doesn't replay
  a backlog.
- Good: the planner is pure, so PIT and boundary tests cover it without threads.
- Bad: topology commands on different Sonos rooms run in the order they reach the topology lock, not enqueue order
  (documented, not serialised further).
- Bad: a Hue toggle pair on a partly lit room cancels although the room isn't fully on or off (owner O16).
- Risk accepted: a light update accepted before an all-off may merge with one accepted after it and outlive the
  sweep (`AGENTS.md`).

## Related

- `docs/PLAN.md` §3.3 (queues, families, staleness, timeouts, shutdown); `docs/STEP-2.md` ("Concurrency rules",
  2b, 2b.1); `AGENTS.md` review focus 1.
- ADR-0004, ADR-0006, ADR-0007.
