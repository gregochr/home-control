### Fixed — a resume of `GET /v1/events` that missed nothing is answered at once

The stream's response headers went out only with the first thing written, so a client that resumed with nothing
missed got no answer until the first heartbeat, 15 s later. `deck-adapter` waits 5 s for the headers, so it gave up
each time and could not resume a quiet stream. Every stream now sends a `: heartbeat` comment as soon as it opens,
behind its snapshot or replay.
