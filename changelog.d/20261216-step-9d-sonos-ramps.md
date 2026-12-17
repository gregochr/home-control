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

Review round 2 (PR #153): a ramp point reads the ramp's view again after every lock wait and under each room's write
lock, so a nudge that wins the volume lock while a point waits is a rebase and not an `overridden` cancel, and a
step's level and its landed time are those of the moment the call goes out. A ramp's end never follows a refused pause
to another coordinator (`TransportRunner.pauseHeld`); the retried end checks the group against the tracked rooms.
`RampRunner.wakeFor` returns a `Wake` (armed delay and whether the pass left nothing undone) instead of a `Duration`
compared by identity. The ramp tests wait for the runner to track a ramp before they move the manual clock: a ramp
is published before the runner is told of it, so under load (PIT's coverage run in CI) the clock could pass the time of
a point that no pass could see yet, and the point was never issued.

Review round 3 (PR #153): a regroup is published without the topology lock, so a group read under T can be stale
after a lock wait. A ramp point reads the room's group again under each room's write lock and compares it with the one
its targets came from (a change writes nothing more and ends the ramp `external-change`), and a ramp's end does the
same with the coordinator's lock held, before the commit point and the pause. The same fix is made for the commands
with the same shape: a group volume checks under each member's write lock, and a transport command or a play with no
members and no volume re-reads the room's coordinator once it holds the coordinator's lock, following a moved room
(`CoordinatorHold`). A ramp now writes every member a group volume writes, including a member with no catalogue key
(a name collision), at the same level under the global cap; before, such a member kept playing at its old volume.

Review round 3b (PR #153): the group re-check is now one structure instead of one fix per path. `CoordinatorHold` makes
every call aimed at a coordinator and `MemberWrite` every group member's volume write, each re-reading the room's group
with its lock held and with nothing between the check and the send, and an ArchUnit rule keeps any other class in
`command` from making those calls. The retry after a refusal now re-reads the group directly under the new
coordinator's lock, and follows a room that moved once more. A ramp's retried end asks again, with the coordinator's
lock held, whether the room was seen stopped. A room that left the topology, or whose group has no coordinator, ends
`gone` or `no-coordinator` instead of `group-changed`. A ramp point whose members are all fixed-volume fails as a group
volume does and ends the ramp. A play with a volume ends the ramp on its own room even when its group cannot be read,
and ends at once with the unusable outcome.

Review round 3c (PR #153): a check followed by a wait before the send is the same bug wherever it is. The two
helpers now keep one order: every step that can block first (locks, a device read, and the ledger calls that take a
queue's lock), then the final checks, which take no lock, then the send. A ramp's pause checks the group and
the stops without waiting (a regroup while it waits for the coordinator still cancels the ramp `external-change`),
takes its commit point, and checks again, so only a regroup that lands while the commit waits for the ramp's queue
ends the ramp as done with no pause. A ramp point that waited for a room's write lock checks again, under that lock, that
the ramp is still the installed one and the point not fenced, so a ramp cancelled or deleted meanwhile writes
nothing; the aim is taken before those checks. A retried play-or-pause (after a refusal) now checks every time against a direct read, as its first check does,
never against the cache a refusal proved stale. A play-or-pause checks the group again after reading the speaker's
state. `RampStops.seen` no longer takes a monitor.

The retry after a refusal (a transport command, a favourite or a stream) compares its fresh read of the room's group
with the coordinator the hold actually sent to, not the one the command started with: a hold that followed the room to
a new coordinator, which then refused, now retries on the coordinator a fresh read finds even when that is the one the
command started with.

Review round 3e (PR #153, platform-core, so Hue too): a ramp counts as replaced by an overlapping newcomer only if it
can be cancelled. An overlap that is past its commit point is not: the newcomer fails `409 ramp-ending`, the problem a
ramp on a queue whose own ramp is committed already gets, so the limit is never exceeded and two ramps never run on
shared lights. A ramp that commits after that check and before the cancel is caught by reading the overlap again after the
cancel: the newcomer then gives way with the same problem.

Review round 3f (PR #153, platform-core and sonos-service): the final checks of a member write and of a ramp's pause now
really wait for nothing. Looking a queue up in the ledger takes the queues' registry monitor, so `newerApplied`,
`ramp()` and a command's sequence could block after the fence check had passed. `CommandLedger.reads(resource)` and
`CommandLedger.sequenceOf(command)` are the blocking steps, made first (`MemberWrite.Member.prepare`), and the checks
read only the `ResourceReads` they found (the published view and the applied log). A ramp's pause also asks, as its last
final check under the coordinator's lock, whether a tracked member has been written since the ramp's base: a set-volume
that lands while a retried end waits for the lock cannot cancel a committed ramp, so it ends done with no pause.

A command cancels, holds or replaces a ramp only if it was accepted after the ramp: an older command that runs late
(a set-volume that waited in another room's queue) leaves a newer ramp alone and still writes. Every ramp cancel in
the services now states its acceptance sequence.
