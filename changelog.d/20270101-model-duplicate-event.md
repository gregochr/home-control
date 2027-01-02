### Tests — the reference model counts no loss for a duplicate event

A duplicate or old NOTIFY under an ended lease is dropped by sonos-service before it looks at the lease, and the model
now does the same. A new event under an ended lease still counts a loss. One music-service stream test now asserts the
time its heartbeat says.
