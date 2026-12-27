# ADR-0039: A pause may wait 30 s, and a later play wins

## Status

Accepted, 2026-12-26, by the owner (30 seconds). The rule that a later play wins was asked for with it, on the
condition that its mechanism stay small.

Amended 2026-12-26: a play of a music service's item ([ADR-0040](0040-an-item-is-provider-type-and-id.md)) is a
later wish too, and is named in the decision below.

## Context

Transport commands are relative: each was `dropped_stale` if it had not started within 5 s, so that a recovered
speaker does not replay a burst of old presses, and each waited at most 5 s for its locks. A pause pressed while a
slow load and Play was running was therefore dropped, and the music played on (shown in PR #193). Losing a pause is
worse than losing a skip: the listener asked for quiet.

A longer wait alone brings a new failure. At a stuck speaker, a pause and then a play could end with the pause run
and the play dropped: silence, against the last thing asked for.

## Decision

- A Sonos pause goes stale 30 s after it was accepted, and may wait for its locks, before its first device call, for
  what is left of that. Not for ever: a speaker back after minutes must not fall silent for an old press.
- A pause that has waited over 5 s sends nothing if a play, play-or-pause, favourite, stream or item accepted after it is
  for a room of its group. It ends `superseded`, naming the newest such command. No new outcome or field.
- The group is read when the pause would be sent, with nothing left to wait for. A later command counts for the room
  it was sent to and the `members` it names.
- Each room's newest such command is remembered, by the household-wide acceptance sequence, at the moment it is
  accepted (`CommandCounts`; `CommandQueues.enqueueTelling` hands the service the accepted command).
- The pause's first lock wait ends one tick past 5 s from its acceptance, and after that it waits in 1 s pieces,
  looking between them, so that a later play does not sit behind it until the play is stale itself. A first piece
  any longer would drop a play pressed just after the pause, and then supersede the pause into it.
- Each of a pause's device calls has its full 5 s from when it is made, even past the run's `max-run` (a liveness
  signal only), and its retry's lock wait has at least 5 s. No platform limit changes.
- Every other command keeps its limits, `playpause` included.

## Options considered

- **Leave it at 5 s.** Simple, and the pause stays lost.
- **30 s with no rule for a later play.** The silence above.
- **Let the later play supersede the queued pause** (give transport a family). The planner works within one queue,
  so it would miss a play on a member room, and it would supersede at once, not only a pause that has waited.
- **Interrupt the waiting pause when a play arrives.** Prompt, but an interrupt can land in a device call.
- **The chosen one:** the pause decides for itself, at the last moment, and looks now and then while it waits.

## Consequences

- A pause survives a slow speaker for up to 30 s, and can take effect that long after the press.
- While it waits, its own room's queue is held: relative commands behind it are dropped after 5 s, as behind any
  slow command. Other queues wait no longer for it than before, but for the one call it now makes, since whoever
  holds the lock it waits for already holds the topology lock.
- Having left a lock's queue between pieces, a pause can be overtaken there by other waiters. Under unbroken
  contention it could reach its 30 s without the lock and fail `lock-wait`.
- A later play that fails or is dropped still wins: the music plays on.
- "Pause, then play" can still end in silence: a pause that has waited 5 s or less is sent as before, and one
  already sent is not taken back. If its call, or its retry, holds the play past 5 s, the play is dropped. What holds
  is only that a pause which has waited more than 5 s is never sent once a later play for its group has been
  accepted before the send.
- A play that names `members` counts for the pause's group if it takes any of its rooms, even if it leaves others
  behind, and those keep playing.
- A superseded pause has already cancelled a ramp on its room, as a pause does when accepted. It has also
  cancelled an older ramp on another room that covers this one, which it does when it starts to run, before it asks
  whether a later play has overtaken it.
- A `playpause` pressed after a waiting pause also wins, though the person may have meant "pause": the deck shows
  what is playing, so the press is a toggle of that.

## Related

[PLAN 3.3](../PLAN.md), [API](../API.md), [ADR-0005](0005-async-commands-per-resource-queues.md),
[ADR-0006](0006-sonos-household-lock-layer.md).
