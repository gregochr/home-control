# ADR-0007: One FIFO spacing limiter per Hue bridge

## Status

Accepted, 2026-12-05, by planning (`docs/PLAN.md` §6.2; the spacing form and the 10/s light class from the API
review and CineLight's restore plan, 2026-12-05; the details in `docs/STEP-3.md` 3a.1, 2026-12-06). "The limiter is
a plain FIFO and merges nothing" is in `AGENTS.md`.

Notes: `BridgeLimiter` matches: `GROUP_SPACING` 1 s, `LIGHT_SPACING` 100 ms, FIFO by ticket, a deadline per
acquisition. Every bridge request goes through `BridgeClient`, which acquires per call, including the probe,
reconciliation and resync reads. Step 9's ramp share of the limiter is not built yet.

## Context

The Hue bridge is shared by everything in the house that talks to it, CineLight's current client included.
Signify's guidance (recalled, not measured) is about 10 light commands and about 1 group command a second. The step
1c spike measured no 429 up to 2 group commands a second on one zone, but the bridge merges events to about one
`grouped_light` event a second, so above 1/s some commands get no event of their own. Commands for different rooms
and zones run on different queues (ADR-0005), so without a shared limit a burst across rooms would exceed the
bridge's rate. Snapshot restore (PLAN §6.6, for CineLight's credits) is the first code that sends one call per light.

## Decision

- **One limiter per bridge, behind all per-resource queues.** Every call takes a ticket and waits until it is first
  in line and the bridge's next allowed time has come. Sending moves that time on by 1 s after a group call
  (`grouped_light`, scene, any GET) and by 100 ms after a light call. There is no stored allowance, so an idle
  bridge grants no burst, and a mix never exceeds either rate.
- **Plain FIFO, no merging.** Merging and supersession are the per-resource queue's job; each group's queue hands
  over one command at a time, so the limiter never holds two commands for one group.
- A multi-call command (a restore) acquires per call, so other groups' commands interleave between its calls and
  wait at most about a second.
- A waiter whose deadline passes leaves the line and fails `device-timeout` with `failedStep: limiter`.
- A 429 is retried with jittered backoff until 5 s after that call's first attempt, then fails `rate-limited`.

## Options considered

- **A spacing FIFO (chosen).** Predictable, fair across groups, easy to test on manual time, and it leaves headroom
  for other clients of the same bridge. Cost: a scene recall on one room can wait about a second behind another
  room's call.
- **A token bucket with a burst allowance.** Faster for a quick sequence of presses, but a burst can exceed what the
  bridge's event merging can report, and the budget is harder to reason about with two call classes.
- **A merging limiter** (plan v1: "bridge-wide rate limiting with merging"). It would duplicate the queue's
  combining rules in a second place and could merge across a command that depends on the group's state.
- **No limiter; rely on 429 handling.** The bridge rarely sends 429 at these rates, and the real cost is lost
  events, which no retry fixes.
- **A higher group rate (2/s)**, which the spike showed the bridge accepts. Rejected for headroom and event
  fidelity.

## Consequences

- Good: no part of the service can flood the bridge, and cross-group order is simply limiter order (documented).
- Good: the limiter is the single place to add step 9's ramp share (one ramp call per slot, only when no command is
  waiting).
- Bad: with several Hue ramps, each room steps roughly every N seconds for N concurrent ramps (accepted in step 9,
  checked on hardware).
- Bad: background reads (probe every 30 s, reconciliation every 5 minutes, resync on reconnect) take group slots too.
- Risk accepted: the 1/s and 10/s figures rest on recalled guidance plus one zone's measurement.

## Related

- `docs/PLAN.md` §1 (rate limits), §6.2, §6.6 and step 9 ("one bridge-wide budget for all Hue ramps");
  `docs/STEP-3.md` 3a.1 ("The limiter", "429 handling"); `docs/SPIKE-1C.md` B results.
- ADR-0005, ADR-0011, ADR-0021.
