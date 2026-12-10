### Fixed — Sonos and Hue state publication and the outcome waiter (H2c.2)

A pinned Sonos portable that is asleep at startup is now registered offline, so a command gets 503 instead of 404
(an unpinned one stays 404 until it wakes). The Sonos catalogue body is built from one publication of the catalogue
and the topology it came from, so a room's coordinator can no longer come from a newer topology. Hue now reports its
groups' states before it publishes the catalogue and `catalogue-changed`, the same order as Sonos (PLAN §3.4).
`OutcomeStore.await` schedules its deadline before the waiter becomes visible to a wake.

A group volume now reads the catalogue and the topology it was built from as one publication, and leaves out a member
the catalogue has not seen yet instead of writing it at the global cap, which can be above its own.
