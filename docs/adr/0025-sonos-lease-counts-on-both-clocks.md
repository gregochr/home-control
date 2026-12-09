# ADR-0025: A Sonos subscription lease has ended when either clock says so

## Status

Accepted, 2026-12-09, by planning (`docs/STEP-4.md`, "Monotonic deadlines"; `AGENTS.md`, "Deliberate decisions").
Notes: built in the sonos-service link follow-up (H3, PR C2). Every other timer in the services is on the monotonic
ticker only; the lease is the one place that also reads the wall clock.

## Context

Every deadline, timer and window in the services is measured on the monotonic ticker (`System.nanoTime`), so a step
of the wall clock (an NTP correction, a VM resume) cannot make a command end early, hang, or run long. A GENA
subscription lease looked like one more such timer: the speaker grants a lease of 1800 s and the link renews it at
80%.

It is not quite the same. On Linux `System.nanoTime` is `CLOCK_MONOTONIC`, which **stops while the host is
suspended**, and the speaker counts the lease in real time. A host that sleeps for an hour after 100 s of a 1800 s
lease wakes with the ticker saying 1700 s remain and the speaker having dropped the subscription long ago. Renewal
timers are on the ticker too, so they fire late. The first renewal then meets a 412 (handled: resubscribe), but until
it runs the link believes it holds a subscription that no longer delivers events.

## Decision

A lease (`Lease`, kept in the `Active`, `Renewing` and lapsing states) holds two ends: a `Deadline` on the ticker and
the wall-clock `Instant` the speaker's lease should end at. **It counts as ended when either has passed**
(no time left on the ticker, or the wall clock at or past the instant). The sweep, the lapsing list and the
shutdown unsubscribe all use that one rule.

- A wall-clock step forwards, or a suspend, ends the lease early: at worst an early, harmless resubscribe.
- A wall-clock step backwards cannot keep a lapsed lease alive, because the ticker has passed it.
- Everything else in the link stays on the ticker only: renewal and retry timers, the SUBSCRIBE backoff, the
  shutdown budget, the resync window, link liveness, the NOTIFY exhaustion window and the SSDP window.

## Options considered

- **Ticker only.** Simple and consistent, but after a suspend the link can hold a dead subscription until a late
  renewal timer finds out. Rejected: it trades a harmless early resubscribe for silent staleness.
- **Wall clock only (what it was).** Correct across a suspend, wrong across a step backwards (a lapsed lease is kept
  and an UNSUBSCRIBE is sent to a lease that is gone) and across a step forwards (all leases at once). Rejected.
- **Either clock (chosen).** Each failure mode of one clock is covered by the other, and the only cost is a resubscribe
  that was not needed after a forward step.
- **A suspend detector** (compare the wall and monotonic elapsed time, resubscribe everything on a gap). More moving
  parts and a threshold to choose; the either-clock rule gives the same result per lease without one.

## Consequences

- The link reads the wall clock in exactly one place, `Lease`. `LinkClocks` carries both sources for it.
- A forward step larger than the time left on a lease makes the next sweep resubscribe that entry; a lease of a day
  is untouched by a step of an hour.
- A lease is counted from the moment the SUBSCRIBE or renewal was sent (both clocks read just before the call), as the
  speaker starts counting when it answers, so a slow call does not stretch our idea of the lease.
- A lease that has ended on either clock is never chosen for UNSUBSCRIBE: not a lapsing SID released by a granted
  SUBSCRIBE, not the SID of a dropped entry, not a shutdown target.
- Recovery happens at the next link tick (`probePeriod`, which runs the sweep), not at once.
- After a forward wall step the speaker still holds the old SID until its real lease ends. It is neither unsubscribed
  (the link believes the lease has ended) nor kept as lapsing, and the speaker's NOTIFYs to the forgotten token are
  refused. The new subscription takes over.
- Liveness and every other ticker-only window (backoffs, the resync window, the NOTIFY exhaustion window, the SSDP
  window) stand still across a suspend, as the ticker does.
- Timer wakeups after a suspend are late, not wrong: a renewal that fires after the lease ended is a 412 and the
  link resubscribes, as it always did.
- Tests step the wall clock by an hour either way with a coupled `ManualTicker`, including "the ticker stands still
  while the wall clock passes the lease", which is what a suspend looks like.

## Related

`docs/STEP-4.md` ("Subscriptions", "Monotonic deadlines"); `AGENTS.md` (deliberate decisions); ADR-0003 (Spring-free
platform-core, where `Deadline` lives); `docs/adr/0016-process-only-health-watchdog.md` (liveness is measured on the
ticker so a clock step cannot halt the process).
