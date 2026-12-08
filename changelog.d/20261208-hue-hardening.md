### Fixed — hue-service hardening: dead streams, revoked keys, partial snapshots

A 503 from any bridge call while the event stream is believed live now takes the bridge offline and forces a
reconnect (a probe that lands mid-boot sees the 503; a reboot wholly inside the probe gap is left to
reconciliation), and a periodic reconciliation forces one when a difference persists on two runs in a row (a lone
difference is usually an event in flight). A refused app key (401 or 403 on the stream open, the full
read, a probe or a command) is now logged once per change of state at ERROR, pointing to `docs/SETUP.md`, and
`bridge/home` reports `keyRejected` (true while the bridge refuses the key; only a success or a catch-up clears
it, so 429s and other errors do not flap it; the per-command log line is gone).
A snapshot that cannot read every light of the group (missing, malformed, or with no `on` state, which no longer
counts as off) fails `device-error` with `failedStep: light/<key>` and keeps the group's earlier snapshot, so a
restore can no longer succeed over a partial one. A light missing from the read also starts a topology
reconciliation. Tests: the `StreamControl` pause tests count the waits instead of
racing a poll, so a pause that returns early always fails them.
A 503 (or other offline-making failure) from a probe, reconciliation read or command that arrives after a replacement
stream has caught up is now ignored (each call notes the catch-up count before it starts), so a late result can no
longer take the recovered bridge offline and abort the healthy stream.
