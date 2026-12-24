# ADR-0038: a room stopped by a speaker rejoining its pair is started again

## Status

Proposed. Accepted and then put on hold by the owner on 2026-12-24 (`docs/STEP-11.md`, section 11): a speaker test showed that
the speakers normally recover by themselves, and the stop probably had another cause. Until it is taken up again, ADR-0037
holds, and rooms that stop by themselves are left alone.

## Context

ADR-0037 left a room that stops by itself alone, because a wrong guess restarts music that someone stopped. On 2026-12-24 a stereo
pair re-formed while one of its speakers was playing radio alone, and the music stopped for good. On radio, a pause in the
Sonos app looks the same to the service as that stop: both read `STOPPED`, and both close the relay's connection.

## Decision

sonos-service starts the favourite again only when the topology shows that the pair re-formed within 10 s of the speaker's
connection to the relay ending, nothing was commanded since the play, no ramp covered the room, it was not muted, and it was
alone in its group. It never raises the volume, gives up
60 s after the stop, and does this at most 3 times an hour for a room. The restart is a `reload` with the guards that exist
already. The full rule is in `docs/STEP-11.md` section 11.

## Consequences

- The proof is the topology, never the way the music stopped.
- A stop pressed in the Sonos app within those 10 s is overruled once. This is the price of the rule, and rare.
- A room under a ramp is left to the client that runs it, so nobody asleep is woken.
- Every restart is logged, and a speaker that keeps leaving is reported by a warning.
- Only the case that was seen is covered: the pair's first speaker returning. Others need evidence first.
