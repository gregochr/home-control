### Added — transition logs: stream back, failed commands, Hue TLS rejection (H6a, D15)

`deck-adapter` logs one INFO line, "The <service> event stream is back", when a stream that was logged as down gets
its snapshot again; one line per outage, and none at the first connect. Every device service logs one INFO line when
a command settles as failed: the command name, the resource path, the problem type URI and the client, and never a
body, value or problem detail. Only a `failed` outcome counts as a failure; superseded, merged, dropped-stale and
abandoned commands are not logged. `hue-service` logs a rejected bridge certificate or identity at ERROR once per
episode, like the refused app key, and at INFO when it clears, with no certificate, bridge id or address in the line.
