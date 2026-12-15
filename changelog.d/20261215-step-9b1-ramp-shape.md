### Added — the shape of a long-running command: `cancelled` and the `ramp` state member (step 9b1)

Both services' outcomes and `command` events gain the `cancelled` status with an optional `cancelReason`
(`replaced`, `deleted`, `overridden`, `all-off`, `external-change`, `paused`, `device-offline`, `resource-gone`) and
`byCommandId`, and every resource's state gains a required, nullable `ramp` member (always `null` until step 9c and
9d let a ramp be created). The event schema, `GET /v1/state`, both `openapi.json` files and `docs/API.md` describe
them. deck-adapter's pacts gain a Hue and a Sonos state with a `ramp` and one with `ramp: null`, proving the mirror
ignores the member, and both services verify them from a real `RampState`. No ramp can be created yet.
