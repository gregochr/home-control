### Added — curved volume ramps in sonos-service (step 9d)

`POST /v1/rooms/{room}/ramp` fades a room's volume, and every room of its group, along a cubic, linear, logarithmic or
wake curve, and can pause the room at the end; `DELETE /v1/rooms/{room}/ramp` cancels it. The ramp shows in the room's
`ramp` state and ends with one `command` event. `Prefer: wait` answers when the ramp has started, never when it ends.
A ramp with no `startAt` starts when the request was accepted.

Any stop cancels a ramp, by the owner's decision of 2026-12-16 as read on 2026-12-17: the room settling `paused`,
`stopped` or with no media after it played, a change of source (not of track) while it keeps playing, or a `pause` on
any room of the group ends it `cancelled paused`. A `PLAYING` to `TRANSITIONING` alone is not a stop, so a wind-down
over a playlist survives its track changes. A state alone never cancels, and the ramp's own pause at its end is not a
stop. A `playpause` ends it only if it pauses. A set volume, a group volume or a play's
volume on a room the ramp is fading, its own room included, ends it `overridden` when the command is accepted, naming
the command in `byCommandId` (null when the cause was not a command, such as a regroup or a speaker's own report); a volume step or a change
made in the Sonos app only moves it. A room that joins or leaves the group ends it `external-change`. A ramp survives a
restart by being posted again with its `startAt`.

New setting, optional: `sonos.ramps.max-active` (16), enforced when a ramp installs. The limits of a ramp request are
`home.ramps.max-duration` and `home.ramps.max-lead`, as for hue-service. `CommandLedger` gains `recordApplied` and
`newerApplied` by acceptance sequence, `pointRefused` (a call the device certainly did not apply takes its aim back out
of the watch's band) and `cancelInstalledRamp` naming the command that cancels; `QueueConfig.livenessLimit()` is public.
`sonos-service/openapi.json` gains the two operations and `RampRequest`.

For the platform: `RampPacer.declined` tells a pacer that a ramp it chose did not get its point because the queue lock
was busy (a pacer that records its choices gives the choice back, or the retry finds the ramp already served and the
point is lost; the default does nothing); `RampWatch.onPausing` lets a service see reports while a ramp's device is
being paused, so a pause that is tried again is not made after the room was seen stopped; `RampStart.Limit` carries the
limit that `RampLink.admit` enforces atomically at install, and `admit` does not count the ramps the install replaces;
`SonosRamps.CANCEL_WAIT` bounds the wait for a cancel (one device call's limit, 5 s). A reset of an idempotent call
followed by a refused repeat is reported as a reset (in doubt), not as undelivered.
