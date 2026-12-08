### Fixed — hue-service hardening: dead streams, revoked keys, partial snapshots

A 503 from any bridge call while the event stream is believed live now takes the bridge offline and forces a
reconnect (a reboot can fit inside the 30 s between probes and leave a dead stream that looked live), and a
reconciliation that finds a difference forces one too. A refused app key (401 or 403 on the stream open, the full
read, a probe or a command) is now logged once per change of state at ERROR, pointing to `docs/SETUP.md`, and
`bridge/home` reports `keyRejected` (true while the bridge refuses the key; the per-command log line is gone).
A snapshot that cannot read every light of the group (missing, malformed, or with no `on` state, which no longer
counts as off) fails `device-error` with `failedStep: light/<key>` and keeps the group's earlier snapshot, so a
restore can no longer succeed over a partial one. Tests: the `StreamControl` pause tests count the waits instead of
racing a poll, so a pause that returns early always fails them.
