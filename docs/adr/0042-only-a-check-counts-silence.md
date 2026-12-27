# ADR-0042: Only a check counts silence against a speaker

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
- Results are ordered by when the call or check **started**, so a late failure cannot undo a newer answer.
- A newly tracked, newly offline or newly returned player is checked every 10 s for 2 minutes; then the 60 s probe.
- A NOTIFY or a discovery reply never sets a player online. It asks for a check at once (at most one every 2 s), and
  voids a silence of a check that started before it, at most once until the player answers.
- The detail is in `docs/STEP-4.md`.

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
