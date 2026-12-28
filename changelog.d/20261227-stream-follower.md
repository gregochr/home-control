### Changed — deck-adapter's stream follower is split from the deck's half (13a.1)

A new `follow` package in deck-adapter follows a service's event stream for any client: it hands each event's header
and raw `data` to a `StreamHandler`, and names nothing of the deck. The deck's half fills its mirror from it, and does
what it did before. The follower can also start from a saved position, moves that position only when the handler
returns, can pause and resume, and tells the handler of heartbeats, disconnects and unreadable payloads. The deck uses
none of these. A handler can also give an
event up as unusable: it is skipped, counted (`skippedEvents` in the adapter's `devices` health component) and fetched
past at a growing delay. The deck gives none up.
