### Added — curved volume ramps in sonos-service (step 9d)

`POST /v1/rooms/{room}/ramp` fades a room's volume, and every room of its group, along a cubic, linear, logarithmic or
wake curve, and can pause the room at the end; `DELETE /v1/rooms/{room}/ramp` cancels it. The ramp shows in the room's
`ramp` state and ends with one `command` event. `Prefer: wait` answers when the ramp has started, never when it ends.
A ramp with no `startAt` starts when the request was accepted.

Any stop cancels a ramp, by the owner's decision of 2026-12-16: a change of the room's playback away from `PLAYING`,
a change of stream while it keeps playing, or a `pause` on any room of the group ends it `cancelled paused`. A state
alone never cancels, and the ramp's own pause at its end is not a stop. A set volume, a group volume or a play's
volume on a room the ramp is fading ends it `overridden`, naming the command in `byCommandId`; a volume step or a change
made in the Sonos app only moves it. A room that joins or leaves the group ends it `external-change`. A ramp survives a
restart by being posted again with its `startAt`.

New setting, optional: `sonos.ramps.max-active` (16), enforced when a ramp installs. The limits of a ramp request are
`home.ramps.max-duration` and `home.ramps.max-lead`, as for hue-service. `CommandLedger` gains `recordApplied` and
`newerApplied` by acceptance sequence, `pointRefused` (a call the device certainly did not apply takes its aim back out
of the watch's band) and `cancelInstalledRamp` naming the command that cancels; `QueueConfig.livenessLimit()` is public.
`sonos-service/openapi.json` gains the two operations and `RampRequest`.
