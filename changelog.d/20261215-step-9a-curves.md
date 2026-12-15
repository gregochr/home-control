### Added — step 9a: the ramp curve maths and the services' scales (nothing wired)

platform-core gains a `ramp` package of pure, device-free arithmetic for curved ramps: the four curves (`cubic`,
`linear`, `logarithmic`, `wake`), a `Scale`, a `RampPlan` that turns a ramp into a `Schedule` of `Point`s (a point where
the value crosses each whole unit, the 500 ms floor per device, colour-only ramps, resume and rebase). hue-service gets
`HueScales.BRIGHTNESS` and sonos-service `SonosScales.VOLUME`. Golden fixtures generated from liminal's own calculators
at a pinned commit, and formula, mirror and boundary tests, pin the curves. Nothing uses them yet: the runner, the
endpoints and the queue changes come in 9b and after.
