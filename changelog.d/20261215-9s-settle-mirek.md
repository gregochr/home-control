### Added — step 9s: per-command settle timeout and Hue group `mirek`

`CommandSpec` gains `settleTimeout()` (empty means the queue's 3 s), and the queue's `DesiredTracker` uses it for a
succeeded command's settling value. Hue's `light`, `on`, `off`, `toggle`, `recall`, `all-off` and `restore` return the transition plus 3 s,
at most 60 s, so a long fade stays in `desired` until the bridge has finished it.

Hue group `reported` and `desired.lighting` gain `mirek`: the rounded (half up) mean of `color_temperature.mirek` over
the group's lit lights whose `mirek_valid` is true, or null. It is approximate (xy-mode lights drop out, each light
clamps to its own range) and is excluded from settle matching, so a requested mirek never keeps `desired` from
settling. Additive only; `docs/API.md` documents both.
