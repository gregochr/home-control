# ADR-0043: Only a check counts silence against a speaker

## Status

Accepted, 2026-12-27, by planning (recorded in `docs/STEP-4.md`, "Player health", and `AGENTS.md`).

## Context

A Sonos speaker was marked offline after two consecutive timeouts that each ran their own full deadline, command
calls included. In production a command's timeout never did: the command's call deadline was taken just before the
client's own limit of the same length, so it was always the one that ran out, and it was dropped. The tests set the
two deadlines by hand and did not see it. The opposite fault was also live: SUBSCRIBE and renewal timeouts counted
at once, and a returning player gets two SUBSCRIBEs in parallel, so one stall could mark it offline.

A speaker off the Wi-Fi is mostly a hard failure (refused, or no route within the 2 s connect timeout), then 503 until
the next 60 s probe even when it is back within seconds.

## Decision

- Only a **check** (the probe of one player: transport, volume and mute) counts a timeout. It is silent if a call
  timed out and none was answered. Every other timeout, whoever's deadline ended it, only asks for a check.
- Two silent checks started at least 10 s apart mark the player offline. Hard failures still do at once.
- Results are ordered by when the call **started** or the check was **claimed**, so a late failure cannot undo a newer
  answer.
- A check is ordered by its **claim**, for everything: one mark, of the player's counts and the ticker together, is
  taken when the check is claimed, though the executor may run it later. Evidence that arrives between the claim and
  the run outdates or voids its failures, and another check is asked for. That may cost one extra check, never a
  wrong offline. A check that had an answer of its own reports no silence.
- A newly tracked, newly offline or newly returned player is checked every 10 s for 2 minutes; then the 60 s probe.
- A NOTIFY or a discovery reply never sets a player online. It asks for a check at once (at most one every 2 s), and
  voids a silence **or a hard failure** of what started before it, for one sign only until the player answers. A
  voided SUBSCRIBE or renewal failure is retried with the usual backoff.
- A hard failure that a later answer outdates does not count; a check is asked for, and a SUBSCRIBE or renewal is
  retried.
- An answer that started before a counted silence or hard failure, or before the player was forgotten and tracked
  again, does not set it online; a check is asked for.
- A check is ordered by the same ticker reading its spacing is measured from.
- An offline player whose address or boot number changes in the topology is checked at once.
- A search runs only while no player is online, and no search is added for this. So one lost speaker among several
  is found by the checks alone: within 10 s in the first 2 minutes, then within 60 s.
- A compound command takes one mark at its start, not one for each SOAP call: the calls are made below the layer that
  knows health, and noting inside the sequence would put the health monitor between the sends of a reload
  (`AGENTS.md`, final checks). What an early mark costs is answered by the check asked for.
- The detail is in `docs/STEP-4.md`.

## Amended, 2027-01-01: a returning player is not read without end

A speaker that fails one request and answers the rest goes offline on that request (a reset is a hard failure) and
online on the next answer. Each return asked for the full reads, and the full reads made the failing request again.
Measured against a speaker that failed one request for ever, in 40 s: over 4,000 requests with 401, which did not stop,
and up to 400 with a reset, in bursts that ended by chance. A healthy speaker gets about 20.

So the full reads a player's return asks for are spaced, for each player. The first is made at once. More within 10 s of
the last become one, made when the 10 s are over, if the player is then usable and still in the topology; whether it
asks for the anchor's two as well is decided then. A forgotten player starts afresh. Subscriptions are still brought in
line at every change, and reads asked for by anything else are as before.

Not changed: `online` may still change twice in 10 s while one request is reset or answered 401, and a read asked for by
a check that found a difference may repeat as often.

Not bounded: one speaker alone, events on, that answers 401 to its grouping or to its favourites, where its answer to
the other of the two comes after the refusal. The 401 disables the only speaker, so nobody is usable and the two
household subscriptions are dropped. The other answer clears it, they are subscribed again at once, and the first event
of each asks for both again. These asks are not a return's reads, so the spacing does not cover them. Over a fake speaker
on a test clock, 2,000 requests, the rig's limit, were made with no time passing. Timed on the real clock, with
favourites 200 ms slower than the rest, it ran in bursts that ended by chance: 145 requests in 40 s, where a healthy
speaker got 13. With what ADR-0045 asks for added, the timed run with a refused grouping did not end: 657 requests in
40 s. With two speakers the anchor moves to the other one and the refusing speaker is asked nothing more, and a
reset instead of a 401 is bounded with one speaker or two.

The mend, not made: keep the last anchor's two subscriptions while nobody is usable, so that a recovery adds no new
subscription and so no first event. It reaches into who the anchor is.

## Options considered

- **Mend the deadline comparison** (count a command's timeout when it ran long enough). One stall seen by two
  overlapping calls still counts twice, and the answer depends on which of two deadlines taken microseconds apart is
  earlier. Rejected.
- **Count every timeout, once per window.** Simple, but a slow operation (adding a long playlist) is not evidence that
  a speaker is gone, and nothing confirms the doubt before the next probe. Rejected.
- **Only a check counts (chosen).** A timeout is a question, and a cheap read answers it. Costs a few extra reads
  for a player that is in doubt and one more class to keep, and offline for a truly silent speaker takes up to two
  checks 10 s apart.
- **Trust a NOTIFY or a discovery reply to set a player online.** Fastest, but anything on the LAN can send one
  (PLAN §5.8). Rejected.

## Consequences

- One stall no longer takes a speaker offline, and a command that times out now has the speaker checked.
- A speaker that accepts connections but stalls 15 to 30 s shows offline briefly.
- `online` may change sooner both ways: offline after about 20 s of silence, and back within 10 s of returning.
- A spoofed or repeated NOTIFY can delay a dead speaker going offline by one check, never hold it.
- Not known: whether a speaker answers a volume read while a large playlist is loading (for the speaker test). If it
  does not, a long add may show it offline briefly.
- Hue's `ownDeadline` and its health rules are unchanged.

## Related

`docs/STEP-4.md` ("Player health"), PLAN §5.7 and §5.8, ADR-0027 (monotonic time).
