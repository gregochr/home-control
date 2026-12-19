### Fixed — a bridge probe that overlaps the service's own reconnect no longer takes the bridge offline

When reconciliation forced the event stream to reconnect, a liveness probe or other background read that had begun
just before could meet the connection the service was tearing down, fail as unreachable, and report the bridge
offline until the new stream caught up (commands answered 503 and ramps skipped points). A bridge call now notes a
mark before it begins, and the mark moves on at every catch-up and every forced reconnect; a result that would take
the bridge offline from a call that began before the latest move is ignored, as one from before a catch-up already
was. A call that begins after the reconnect is judged as before, so a dead bridge is still found.
