### Added — relative Hue brightness for dials

`POST /v1/{rooms|zones}/{key}/brightness/up` and `/brightness/down` make a room or zone brighter or dimmer by a step
(`step`, 1 to 100, default `hue.brightness-step`, 5; `transitionMs` at most 800). The bridge applies the step to each
lit light; from off, up turns on at the step and down does nothing, and down never turns lights off. A command that
does nothing now leaves `desired` as it was, and a snapshot restore no longer holds the state from before the fade in
`desired` once its calls are sent, so a toggle or a step pressed during the fade sees what the bridge reports.
