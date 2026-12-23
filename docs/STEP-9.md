# Step 9: curved ramps in the services, then liminal and CineLight move onto them

Plan v4, 2026-12-15. v1 was reviewed through two lenses (core design and concurrency; clients, API, tests and
delivery), and v2 (with the owner's answers of 2026-12-15) and v3 each through a refuter. Every finding is folded in
and listed in the review log at the end. The design in PLAN §10 step 9 and ADR-0021 is taken as decided. This file
turns it into classes, packages, PRs and tests. It folds in H5 decisions D13 (the ramp runner as a platform
primitive, with a per-spec settle), D23 (Hue `mirek` in state) and D29 (snapshot ownership, answered by the owner),
and refines D13 in one deliberate way (2.2).

The owner answered every open question on 2026-12-15, accepting each recommendation, and accepted the plan's
settled defaults (marked "accepted by the owner 2026-12-15" where they are made). On the same day the owner moved
CineLight's trigger from Plex to CineFilm (section 4). No question is open. What remains open is hardware: the curl
probes before 9c and 9d (section 6) settle it.

## Owner decisions (2026-12-15)

Each is folded into the section named.
- **OD1 Outside change during a ramp:** Hue cancels (`external-change`); a Sonos volume change from outside rebases
  the ramp, as a nudge does. This changes PLAN's wording, which said cancel for both (2.4; was question 7).
- **OD2 Snapshot ownership (D29):** one snapshot per group in v1, documented: a second client's snapshot replaces
  CineLight's (4; was question 13d).
- **OD3 liminal's dusk start:** the group's current brightness, `from` omitted (4; was question 14).
- **OD4 The dusk fade's extra 10 minutes:** kept as liminal's setting, and the fade ends off (O6) (4; was question
  15).
- **OD5 liminal's Spotify path:** dropped (4; was question 21).
- **OD6 CineLight on pause:** keeps recalling the stop scene (4; was question 22).
- **OD6b Pause during the credits** (owner, 2026-12-15, replacing C8's first answer): a pause after the credits
  restore still recalls the stop scene, cancelling the fade-back; a resume after the restore does nothing (4).
- **OD7 Wake lights:** keep the mapping of brightness % to volume % (4; was question 24).
- **OD8 Already-playing music at sleep:** kept. liminal skips the stream post when the room is `PLAYING` (4; was
  question 29).
- **OD9 CineLight's trigger source:** Plex is being turned off. CineLight's webhooks come from CineFilm
  (`~/IdeaProjects/cinefilm`, foundation plan phase 6), which sends Plex-compatible webhooks in Plex's multipart
  `payload` format to `CINEFILM_WEBHOOK_URLS`: `media.play`, `media.pause`, `media.resume`, `media.stop`, and
  `media.scrobble` at the credits marker (or 92 %), so restoring on `media.scrobble` is the credits moment and no
  media-server read or secret is needed. CineLight's `POST /plex` stays the intake. A per-playback skip
  flag ("Dim the lights" off) must be respected (4).
- **OD10 The plan's defaults** (was questions 2–4, 6, 9–12, 13b, 17–20, 23, 25–27) are accepted as written.

Question 28 (a Plex secret to read credits markers) is withdrawn: with CineFilm sending `media.scrobble` at the
credits marker, there is nothing to read.

## Why

liminal fades lights at dusk with a cubic curve, colour temperature moving linearly from 222 to 500 mirek. It fades
Sonos volume for sleep with a logarithmic curve, and raises it for an alarm in wake steps. Today it does every step
itself:
- **Hue:** a Quartz job per brightness level calls the bridge directly, through `hue-java-client`. That client
  trusts every certificate and swallows errors.
- **Sonos:** a sleeping thread calls the Sonos cloud API.

CineLight recalls a start scene or a stop scene with a 10 s transition through the same `hue-java-client`. Its
intent, a fade back to "how the room was" over the credits, needs the snapshot and restore already built in step 3c.
Its webhooks will come from CineFilm instead of Plex (OD9).

Read from the code (liminal `origin/main` 61805b5, CineLight `master` 5de9456):

- **liminal dusk fade** (`DuskLightFadeScheduler`, `DuskLightFadeStepCalculator`, `DuskLightFadeCalculator`,
  `HueFadeStepJob`):
  - There is one Quartz one-shot job per level of the 1–254 brightness scale, from `startBri − 1` down to 1, plus an
    off step at the end.
  - Each level is placed at `p = 1 − (b/start)^(1/3)`. Colour temperature is `round(222 + p × 278)`.
  - Each step's transition is the gap to the next step, at least 500 ms. The off step's is 3 s.
  - The same job targets every configured `grouped_light` in turn. liminal's settings refuse a configuration that
    holds a zone and a room inside it, so its own fades never overlap.
  - The fade lasts the sleep ramp plus 10 minutes. Its start brightness is derived from the speaker's start volume
    (`round(volume × 254 / 100)`), not read from the lights. Its steps send no `on`, so lights that are off stay off.
  - When the sleep ramp ends, `SleepService` calls `cancelFade`, which deletes the Quartz group. That deletes the
    pending steps, including the off step, so the lights are left part-way (the bug owner decision O6 names), and
    the extra 10 minutes are never reached.
- **liminal sleep** (`SleepService.buildRampSchedule`, `FadeCurve`):
  - At start it skips the play call when the speaker is already `PLAYING`, to avoid an audible restart
    (`SleepService:227-233`).
  - `LOGARITHMIC`: 1-level steps at `p = −ln(v/start)/4`, each gap `max(500, round((p − pPrev) × total))`, with
    progress clamped at 1.0. From a start above about 54.6 the lowest levels therefore fall after the deadline and
    are sent at 500 ms gaps.
  - `LINEAR`: 2-level steps at equal gaps.
  - The ramp sets "group volume" on several cloud devices, pauses at the end, and restarts playback on any `PAUSED`
    or `IDLE` callback. Repeated step failures push a "struggling" message to the UI.
- **liminal wake** (`AlarmJob.volumeAtStep`, `rampVolume`):
  - `steps = min(range, minutes)` and `volume = start + (range × i + steps/2) / steps`. Only rising wake exists.
  - The lights are set to `brightness% = volume%` at each step, with no transition, so they step instead of gliding.
  - Snooze (9 minutes) and stop end the alarm's ramps.
- **CineLight** (`PlexEvent`, `PlexCommand`, `HueSceneController`):
  - `media.play` and `media.resume` recall the start scene; `media.pause`, `media.stop` and `media.scrobble` recall
    the stop scene.
  - `PlexCommand.run` (78-90) skips the call when the Hue switch is off, the media type is unknown, or the event is
    disabled for that media type in `PlexCommandConfig`.
  - The recall goes through `HueBridgeClient.activateScene`, with a hard-coded 10 s duration and no timeout.
  - It makes no ramp, no brightness call and no Sonos call.
  - It holds no Plex token or server URL. `PlexMetadataDto` keeps `title`, `duration`, `type` and a few labels, but
    not `ratingKey` or `viewOffset` (the sanitiser lists `viewOffset`, the DTO drops it).
  - Its intake is `POST /plex`, in Plex's multipart `payload` format. Plex is being turned off (OD9): the same
    webhooks will come from CineFilm, which doesn't send any yet (its phase 6). CineFilm sends `media.scrobble` at
    the credits marker (or 92 %), and adds a skip flag to a playback's payloads when "Dim the lights" is off.

So the services give liminal its curves (liminal is the reference for them, not the specification: where the plan's
formulas and liminal differ, the service keeps the formulas and the difference is recorded), without its bugs and without a client-side scheduler. CineLight
needs only what exists today (recall, snapshot, restore and the catalogue), plus a decision on snapshot ownership
(D29).

## 1. Goals and non-goals

**Goals**

1. Add `POST …/ramp` and `DELETE …/ramp`:
   - on Hue rooms and zones: brightness, colour temperature, or both;
   - on Sonos rooms: the volume of every room of the room's group, each room capped at its own maximum (O8).
2. Offer the four named curves, `cubic`, `linear`, `logarithmic` and `wake`, in either direction and on either
   device (O5, O21, O22). Golden comparison tests against liminal's calculators cover the cases liminal uses, asserting each documented difference exactly.
3. Build the ramp runner once, in `platform-core` (D13): an absolute schedule, cancellation with a reason, progress
   as a `ramp` member of the resource's state, liveness, and stopping before the queues drain. Each service supplies
   its scale, its device steps and its pacing. Hue's pacing is the bridge-wide budget; Sonos's is the curve's own
   schedule.
4. Keep every existing rule: per-resource queue order, the Sonos T, C, V and W lock order, the Hue FIFO limiter, the
   applied ledger, settling, and "nothing interrupts the running command".
5. Add Hue `mirek` to the group's `reported` state and to `desired.lighting` (D23), so `mirekFrom` can default.
6. Add `CommandSpec.settleTimeout()` (D13), so a long Hue transition doesn't drop `desired` after 3 s.
7. Move liminal onto both services and delete its curve, Quartz-step, cloud-Sonos and `hue-java-client` code. Move
   CineLight onto hue-service, driven by CineFilm's Plex-format webhooks, and delete its `hue-java-client` use.
8. Run the step 9 hardware checks with the owner: the probes the design depends on before 9c and 9d, the rest after
   the release.

**Non-goals**

- No client-supplied point lists, and no curve beyond the four (O5).
- No durable ramp state: a restart loses every ramp, and a client re-posts it (O10, ADR-0021).
- No ramp key on the deck and no deck-adapter feature. The adapter's tolerant reader ignores the new `ramp` member
  (proved by a pact in 9b1). An admin-app view of ramps is after v1. The Commands page already shows the new
  `cancelled` status as text.
- No change to snapshot and restore themselves. Restore stays one long transition per light, ending early past the
  bridge's maximum (PLAN 6.6, decided). It is not rebuilt on the ramp runner.
- No Sonos group mute, seek, or proportional group volume (O8).
- No Spotify in the services. liminal drops its Spotify path (OD5).
- No Plex in the picture: CineLight reads no media server, and its webhooks come from CineFilm (OD9).
- `hue-java-client` and `sonos-java-client` are not changed (ADR-0024). They simply lose their users.

## 2. The ramp model

### 2.1 The request

The same body on both services. The JSON shows the field shapes only:

```json
{"rampKey":"dusk-1","curve":"cubic","from":60.0,"to":0,"mirekFrom":222,"mirekTo":500,
 "durationMs":2100000,"startAt":"2026-12-14T22:00:00Z","thenOff":true}
```

| Field | Hue | Sonos | Rule |
|---|---|---|---|
| `rampKey` | required | required | 1–64 characters of `[A-Za-z0-9._-]`. The idempotency key, scoped to the resource. |
| `curve` | required | required | `cubic`, `linear`, `logarithmic` or `wake`. |
| `from` | optional | optional | Hue: a decimal percentage, 0 ≤ from ≤ 100, two decimals (0 means off). Sonos: an integer 0–100. Absent means the current value, read when the ramp starts (from `desired`, else `reported`, as a toggle reads). On Sonos that is the **addressed room's** volume, not a group mean, and `docs/API.md` says so. |
| `to` | required | required | As `from`. Hue `to = 0` ends with an off call. Sonos `to` above a room's cap is clamped per room and still succeeds, as `set-volume` does (O8). |
| `mirekFrom`, `mirekTo` | optional | ignored, as unknown fields are | 153–500. `mirekFrom` without `mirekTo` is 400. `mirekFrom` absent means the group's reported `mirek` (D23); if that is null, the ramp fails at start (`failed`, `conflict`, `reason: no-mirek`). Default, accepted by the owner 2026-12-15 (was question 17). |
| `durationMs` | required | required | 1,000 ms up to `home.ramps.max-duration` (default 4 h). Default, accepted by the owner 2026-12-15 (was question 2). |
| `startAt` | optional | optional | An RFC 3339 instant with an offset. Absent means when accepted. At most `home.ramps.max-lead` ahead (default 1 h) and at most `max-duration` behind. A `startAt` in the past must carry `from`, and `mirekFrom` when `mirekTo` is given (O10).
The window is checked at intake against the platform's `Clock` bean, the same clock `RampClock` converts with; a
provider test never pins that clock, so a pact with a past `startAt` takes it from the provider state (now minus a
fixed offset) rather than a fixed instant (2026-12-15). The window is a default, accepted by the owner 2026-12-15 (was question 4). |
| `thenOff` | optional | optional | Default false. Hue: the lights go off at the end. Sonos: the coordinator is paused at the end. |

A body that fails a rule is 400 `invalid-request`, with a detail naming the field. When `from` is given,
`from == to` with no mirek change is also 400, as PLAN says ("a ramp that changes nothing is 400"). **PLAN's 400 is
kept.** One case can't be a 400: a defaulted `from` that turns out equal to `to` is known only at run time, after
the 202. That ramp has no points: it waits until `endAt`, applies `thenOff` if asked, and succeeds with `noop`
(liminal's dusk fade on lights already off, OD3, relies on it). 9.0 records this in PLAN as a deliberate addition:
PLAN's rule covers what intake can see, and the run-time case ends `noop`.

`Validation.ramp(JsonNode)` exists in each service's `command` package, beside the existing `Validation`, and
returns a `RampRequest` record. The shared field rules go in `platform-core`'s `ramp.RampFields`, so Sonar's
duplication gate isn't tripped by two copies: `rampKey`, `curve`, `durationMs`, `startAt` and `thenOff`. The numeric
ranges stay per service.

### 2.2 Curves, levels and points

**Where the code lives: a deliberate refinement of D13.** D13 says "the curves … stay in the services", and PLAN §2
says the platform holds no device knowledge. This plan splits the curve code along that second line:

- `platform-core` holds only the **device-free math**, in a new package `org.gregochr.home.platform.core.ramp`:
  each curve's `f`, its inverse, and placing points by units. It is pure, Spring-free, uses no clock and names no
  device. Both services need it, and two copies would trip Sonar's duplication gate.
- **Each service defines its own `Scale`**: what a unit is, the device's range, and `linear`'s step. Hue brightness
  lives in hue-service (`HueScales.BRIGHTNESS`), Sonos volume in sonos-service (`SonosScales.VOLUME`). So the curves
  as the owner sees them (a shape on a device's quantum) stay in the services, and the platform holds arithmetic.

This is not what D13 says. It is recorded as a dated, explicit refinement of D13 in the ADR-0021 amendment and in a
note under D13 in `docs/H5-REVIEW.md` (both in 9.0), not claimed as D13.

The types:

- **`Curve`** (platform) is an enum: `CUBIC`, `LINEAR`, `LOGARITHMIC`, `WAKE`. Each has its falling shape `f(p)` with
  `f(0) = 1`, and its inverse:
  - `CUBIC`: `(1 − p)³`;
  - `LOGARITHMIC`: `e^(−4p)`;
  - `LINEAR`: `1 − p`;
  - `WAKE`: has no continuous shape; it is stepped by the formula in PLAN (below).
- **`Scale`** (platform type, service values) is a record: units per device value, the lowest and highest unit,
  `linear`'s step in units, and `wake`'s step unit. It turns a device value into units and back.
  - `HueScales.BRIGHTNESS`: 2.54 units per percent (the bridge's 1–254 scale), `linear` step 1. A unit `u` is sent
    as `round(u / 2.54)` to two decimals, half up. `wake` counts its range in **whole percent**, so a Hue wake ramp
    lands on the same levels as the volume ramp it mirrors (O3).
  - `SonosScales.VOLUME`: 1 unit per level, `linear` step 2, `wake` step 1.
- **`RampPlan`** (platform) is a record: curve, scale, `fromUnits`, `toUnits`, `mirekFrom`, `mirekTo` and
  `durationMs`.
- **`Schedule`** (platform) is the list of `Point(offsetMs, units, mirek)` that `RampPlan.schedule()` computes as
  PLAN step 9 says:
  - a point where the value crosses each whole unit, found by inverting the curve;
  - falling is `v(p) = to + (from − to) × f(p)`, and rising is the falling ramp played backwards;
  - `logarithmic`'s levels past `p = 1` are dropped, with a jump to `to` at `durationMs` (PLAN step 9, decided:
    "nothing is ever scheduled after it");
  - `wake`: `range = |to − from|` in the scale's wake units, `minutes = floor(durationMs / 60000)`,
    `steps = max(1, min(range, minutes))`, gap `durationMs / steps`, value at step `i` as PLAN gives, so a ramp
    under a minute is one step at `durationMs` rather than a division by zero;
  - Sonos `linear` steps at equal gaps with integer rounding;
  - a colour-only ramp has a point at each whole mirek;
  - **the 500 ms floor**, per device: on Sonos it applies to the **gap** between points (a short gap pushes later
    points, as liminal's `max(500, …)` does); on Hue it applies to the **transition** of each call, and never moves a
    point's offset.
  - **On fractional `from`:** the levels are the whole units strictly between `fromUnits` and `toUnits`, then `to`.
    For an integer `from` this is liminal's `start − 1 … 1`, then off.
- **`Schedule.unitsAt(offsetMs)`** is the curve's value at any time:
  - for Hue, the points linearly interpolated, so a call always aims at a point on the curve, and `wake` glides (O3);
  - for Sonos, the last point crossed.
- **`Schedule.from(offsetMs)`** resumes at a point in time (O10).
- **`RampPlan.rebase(units, atOffsetMs)`** is the same curve over the remaining time, from a new level (O2).

*As built in 9a* (`platform-core` `ramp`; nothing wired), where the code adds to the text above:
- `Scale` also holds the device's `Stepping` (`GLIDING` for Hue, `STEPPED` for Sonos), which decides where the 500 ms
  floor applies and what `unitsAt` returns between points, and `valueDecimals` (2 for Hue, 0 for Sonos).
  `linearStep` above one unit means equal gaps between levels that far apart (Sonos); one unit means a point at each
  whole unit by crossing (Hue).
- A `Schedule` also carries `originMs` (0, or the offset it was resumed at by `from(offsetMs)`, which keeps the
  original offsets of the points still to come), and `transitionAfterMs(i)` gives a Hue call's transition (the gap to
  the next point, at least 500 ms).
- **Deliberate floor rule (accepted by planning 2026-12-15):** on a stepping device a point that the floor's push would
  leave less than 500 ms before `durationMs` is dropped with every later one, because nothing is scheduled after the
  end and the target must land exactly on `durationMs`. A first point at offset 0 is not pushed, since the floor is a
  gap between calls and nothing precedes it. Both halves are pinned by tests.
- A rising `logarithmic` ramp's jump at 0 goes to the highest whole unit its mirror drops (the first level the curve
  reaches); a falling one jumps to `to` at `durationMs`. Accepted by planning 2026-12-15: it is what the mirror rule
  (a rising offset is `durationMs` minus the falling offset) implies.
- `rebase` with a level that reaches or passes `to` leaves `from == to`, so its schedule has no points.

There is one deliberate difference from liminal. A liminal Hue step sends level `b_i` at `t_i` with a transition
lasting until `t_{i+1}`, so the light reaches each level one step late. The service aims each call at
`unitsAt(nextCallTime)`, so the light is on the curve when the call ends. Golden tests compare the **schedule** (the
offset of each level), which is identical. The bridge calls are tested against the resampling rule in 2.6.

### 2.3 The runner in the platform (D13)

The runner lives in `platform-core`'s `command` package, because a ramp's state is held under its resource queue's
lock (PLAN). The new types are below.

**Outcomes and statuses**
- **`Outcome.Ongoing(RampStart start)`**, a new `Executed` variant: the command has resolved and validated a ramp,
  which the queue installs itself (below). It is never settled as an outcome.
- **`Outcome.Cancelled(CancelReason reason, CommandId by)`**, terminal. `CommandEventStatus.CANCELLED`
  (`"cancelled"`). The outcome JSON and the command event gain an optional `cancelReason` and an optional
  `byCommandId`. Both are additive, and clients already tolerate unknown statuses.
  - `cancelReason`, not `reason`: a problem's `reason` extension already means something else (`no-snapshot`,
    `ramp-limit`), and a failed outcome carries a problem in the same JSON.
  - `byCommandId` is the command that cancelled the ramp, beside the existing `intoCommandId` (the command a
    superseded one was merged into). `docs/API.md` lists the two together, so the pair reads as one convention.
- **`CancelReason`**, serialised in kebab case like problem reasons: `replaced`, `deleted`, `overridden`, `all-off`,
  `external-change`, `paused`, plus two the PLAN list lacks: `device-offline` and `resource-gone`. The two additions
  are used only by the give-up rule in 2.8, and they go into PLAN §10 in 9.0.

**The ramp and its runner**
- **`ActiveRamp`** is the queue's ramp slot, mutable and touched **only under the queue lock**: the ramp command,
  the `RampPlan` (immutable, replaced on a rebase), `startTick` and `endTick` on the ticker, the resolved values and
  the value before the ramp, a **base sequence per member** (2.4), the pending-rebase marks keyed by the nudge's
  command id (2.4), the `phase` (`SCHEDULED`, `RUNNING`, `ENDING`, and Sonos `PAUSING`, 2.5), `watchArmed` (the
  first call has landed, R1), `onPending` (an `on: true` has not yet landed, R2), the last two values sent,
  consecutive failures, the last problem, and the next due tick.
- **`RampView`** is an immutable record snapshot of the slot: every field above, copied (the per-member sequences
  and the marks as immutable maps). The queue builds a new `RampView` at the end of every critical section that
  changes the slot, exactly as it rebuilds `QueueView`.
- **`QueueView` holds the `RampView`, never the `ActiveRamp`.** `QueueView(running, queued, points, ramp)` is
  published atomically by `PublishedView`, so a lock-free reader (`sequenceOf`, `status`, the runner, the pacer,
  the shutdown fallback) sees the running command, the queues and the ramp as one consistent, immutable whole, and
  can never read a slot half-changed. **The runner and the pacers read only `RampView`s**; the SPIs below take
  `RampView`, not `ActiveRamp`.
  - `Settler.settleAll(stuck)` also settles `stuck.ramp()`'s command `abandoned`, and clears the `ramp` member with
    `pendingCommandId` and `desired`. It discards `stuck.points()` and a running point without settling them (they
    have no `Settlement` and emit nothing).
- **`RampState`** is a record serialised as the `ramp` member (2.7). It is computed **only** inside the queue's
  `publish()`, from the slot it publishes. No other path writes it.
- **`RampRunner`** is one per service. It runs on the `Scheduler` seam, re-arming itself with
  `scheduler.schedule(...)` at the next due tick, and holds the set of active ramps as (resource, ramp id) pairs.
  It keeps no copy of a ramp's state: at each wake it reads each ramp's current `RampView` from the queue's
  published view. **Dropping ended ramps:** a queue that clears its slot (any final outcome, a replace) calls
  `runner.forget(rampId)` after releasing its lock (a non-blocking removal from a concurrent set); as a backstop, a
  wake drops any pair whose published slot no longer holds that ramp id. Each wake:
  1. it asks the service's `RampPacer` which ramps issue a point now, and when to wake next;
  2. for each, it calls `ResourceQueue.tryEnqueuePoint(RampPoint)`, which **tries** that queue's lock and never
     waits for it. The scheduler's thread is shared, so it must not block behind a worker or a stalled hook. A miss
     leaves the ramp due, and it is tried again at the next wake, which is re-armed no later than 250 ms ahead
     while any ramp is due. A point is resampled at send time (2.5, 2.6), so a late enqueue costs nothing on the
     curve.

  It holds at most one queued point per resource. It registers a `ramps` check in the `LivenessRegistry`: the
  runner has woken within its due time plus 30 s.
- **`RampPoint`** is an internal `CommandSpec` record: `rampId`, `plannedTick`, `kind` (`STEP`, `END` or `HOLD`).
  Points use a separate lane of the resource's queue, published as `QueueView.points`:
  - they never enter the outcome store, the event ring or `GET /v1/commands`;
  - they set no `pendingCommandId`, `desired` or settling value;
  - they don't count towards the 16-entry bound;
  - they never combine or supersede, and are never planned through `onRamp`, so a ramp's own points never cancel it;
  - they run on the resource's worker, in queue order with user commands, so a point and a user command never run
    at once on one resource.

  **Liveness.** A running point is a `RunningCommand` flagged internal, in `QueueView.running`, so the existing
  `running` check (`max-run` + 30 s) trips on a wedged point exactly as on a wedged command. With nothing running,
  `headWaitingSince` takes the older of the queue head and the oldest point. Abandonment (`dropLeftovers`,
  `settleAll`) skips internal entries when settling, so it never records an outcome or emits an event for a point.

  **Every path that reads the running command or the queue skips internal entries**, by name:
  `pendingCommandId()` (a point is never pending), `runningBefore` (a running point is never "the command before"
  a sweep's report), `supersedeQueued` (a queued point is never swept), `status`, `sequenceOf`, and the `Settler`.

  **A running point is fenced against a later override** (Codex, PR #129: C7). Cancelling a ramp drops its queued
  points, but a point already taken by its worker can be paused before it sends, for example waiting at the Hue
  bridge limiter, while `all-off` or another override cancels the ramp and sends its own call. Two rules stop the
  late point from undoing the override (a wake point's `on: true` relighting a room after `all-off`):
  1. **A send-time fence.** The point executors (`HueRampPoint`, `SonosRampPoint`) read the ramp's cancel mark
     again **after** acquiring the limiter or the device lock and immediately before the device call, and send
     nothing if it is set (the point ends as skipped, and `pointDone` ignores it). This catches the common case
     without a visible flash.
  2. **A completion barrier for the override.** The fence alone leaves a window between its read and the send, so
     every override that cancels a ramp waits for that ramp's running point to finish before it sends its own call:
     `ledger.cancelRamp` returns the running point's completion future, and `AllOffRunner.sweep`, the overlap
     cancel in `HueExecutor` and the family cancel at command start await it (bounded by `max-run`, as `awaitOlder`
     already is) before their device call, and **before taking the limiter or any device lock**, so the barrier can't
     wait on a point that needs what the override holds. On the ramp's own queue the point and the command share one
     worker, so the future is already complete. So the override's write always lands after any point of the ramp it
     cancelled. This is a dedicated barrier, separate from `runningBefore`, which keeps skipping points.

  Gated-point tests: a Hue wake point held at the limiter while `all-off` runs (the point sends nothing, and the
  sweep's off is the last call), the same with the point released after its fence read (the sweep waits for it and
  its off still lands last), and the same for a zone `off` and a Sonos `set-volume`. A point's
  spec has **no family** (`family()` is empty), so a family match can't select one even where a path is missed; a
  test per path checks it.

  A `STEP` or `END` point's executor result is handed to `ActiveRamp.pointDone(result)`, under the queue lock. A
  `STEP` or `END` point whose ramp has been cancelled by the time it is taken is discarded without running. Taking
  an `END` point sets the ramp's phase to `ENDING` (2.4). A `HOLD` point is **detached** (2.9): it carries its own
  target and is not tied to the ramp being alive.
- **`RampPacer`** is an SPI the service supplies:
  - `Optional<Long> nextCall(RampView, long nowTick)` for each ramp;
  - `List<RampView> choose(Collection<RampView> due, long nowTick)` for the shared budget.

  The Sonos pacer takes every due ramp. The Hue pacer is in 2.6.
- **`RampWatch`** is an SPI the service supplies: `WatchResult onReport(Object previous, Object reported, RampView
  ramp)`. It is a pure hook, called by `ResourceQueue.onReported` under the queue lock, for the resource's own ramp
  **and for every ramp that covers the resource as a member** (Codex, PR #129). A member's queue usually holds no ramp
  of its own, so `onReported` also looks up the covering ramps lock-free, from the published `RampView`s (the same
  scan as R23, by member key, through `SonosRamps.covering(player)`), and calls the watch for each with that
  `RampView`. A member's report never takes the ramp's queue lock: a `CANCEL` or `REBASE` for a covering ramp is
  returned as a deferred action and applied through `ledger.cancelRamp` or `RampLink.rebaseRamp` (package-private, stamped) after the member's
  lock is released (S8). Test: a member's outside volume change rebases, and its pause cancels, a ramp whose own queue
  is on another room.
  It answers `NONE`, `CANCEL(reason)` or `REBASE(units)`. It is given the previous report too, so it can act on a
  **change** rather than a state (2.4). It answers `NONE` until `watchArmed` (the first call has landed, R1), and in
  phase `ENDING` it never cancels for the ramp's own end (2.4).

**The queue installs the ramp itself (no `startRamp`).** The ramp command's executor (`HueRampStarter`,
`SonosRampStarter`) only resolves and validates; it makes **no device call**. It returns
`Outcome.Ongoing(RampStart)`. The worker's `finish()`, in the **same critical section that clears `running`**:
1. if the existing guard `running != finished || view.abandoned()` holds (shutdown's stuck-lock fallback took the
   queue and settled the command `abandoned`), installs nothing: the ramp never starts. (`max-run` is a liveness
   signal, not an interrupt: nothing settles a running command early, so there is no watchdog case here.)
2. if `RampRunner` has stopped (shutdown has begun), settles the command `abandoned` and installs nothing (S6);
3. else replaces any active ramp on the resource, settling the old one `cancelled replaced` with `byCommandId` the
   new ramp command, and dropping the old ramp's queued point;
4. installs the new `ActiveRamp` in the slot, publishes the view (with the `RampView` and the `ramp` member), and
   hands the ramp to the `RampRunner`;
5. calls `outcomes.wake()`, as `finish()` already does, so a `Prefer: wait` held on the ramp command re-checks and
   sees it installed (2.9).

`finish()` never calls `Settler` for the installed ramp command: it stays unsettled, and `running` in `status(id)`,
until its final outcome. The first device call is the ramp's first point, enqueued by the runner at once when it is
due now (the Hue `on: true`, or the Sonos start level: a Sonos ramp is first due at its origin, so the room is written at
the ramp's start level at once and does not wait at its old volume for the first point, unless the first point is
within the 500 ms floor of the origin, which is then the first call). So there is no window in which a ramp has touched a device
but is not in the slot, and no second lock scope to race with.

**`CommandSpec` gains two default hooks, both pure:**
- `default RampEffect onRamp(CommandFamily rampFamily)`, returning `NONE`, `CANCEL(reason)` or `REBASE`. The default
  is `CANCEL(overridden)` when `family()` equals `rampFamily`, else `NONE`. The planner evaluates it at enqueue,
  under the queue lock, for the resource's active ramp. `CANCEL` settles the ramp `cancelled`, with `byCommandId`
  the new command, and drops its queued point. A point already running finishes first: nothing interrupts the
  running command. `REBASE` means "don't cancel": the nudge rebases the ramp when it succeeds (2.4).
  - **A ramp is cancellable from the moment it is accepted** (Codex, PR #129: C3 to C6). A ramp command is
    **pending** from enqueue until it installs or ends: first queued, then resolving (its starter running). The queue
    keeps its pending ramp commands in a field of the slot, `pending`, beside the active ramp, which keeps running
    untouched until a new one installs (step 3 above). It is published in `QueueView` under the queue lock that
    changes it, but not in the `ramp` member of the resource's state, which shows only the active ramp. Every
    cancellation path that targets the resource acts on the active ramp **and on every pending ramp command accepted
    before the cancelling command** (lower acceptance sequence), so it finds a ramp exactly as it finds an installed
    one, whether that ramp is queued, resolving or running:
    - a same-queue command's `onRamp` at enqueue (C3: `off` accepted while a wake ramp resolves; C6: a partial
      `light` accepted while the ramp command is still queued behind another command);
    - a cross-resource override: a Hue command or `all-off` on an overlapping group, which cancels through
      `ledger.cancelRamp` on the room's queue (C4: `off` on a containing zone while the room's ramp resolves);
    - `DELETE …/ramp` (C5: liminal's snooze or stop while the ramp resolves).

    Cancelling a pending ramp only marks it cancelled, with the reason and `byCommandId`, under the queue lock. A
    marked ramp command that is still queued is settled `cancelled` when the worker reaches it, without running its
    starter. A marked one that is resolving can't be settled while its starter runs, so `finish()` checks the mark in
    the install's critical section: it does **not** install, the command ends `cancelled` with that reason, and no
    point is ever sent. A nudge accepted before a pending ramp does not move it: the ramp keeps its explicit `from`
    (decided 2026-12-15, the review of 9b2). A member nudge accepted while the ramp resolves is handled at install
    (2.4).
    `DELETE` on a pending ramp answers 200 with `status: cancelled`, `cancelReason: deleted`, from the mark, so
    liminal's `no-ramp` case means only "no ramp at all". If the starter throws, the ramp leaves `pending` in the
    same critical section as the `Failed` settle. A pending ramp is never handed to the runner and never paced; the
    watch is unarmed (R1). Gated-worker tests, each holding the worker or the starter and releasing it after the
    override: same-queue `off` and partial `light` with the ramp queued, the same with it resolving, zone `off`,
    `all-off`, `DELETE`, a Sonos nudge (rebase applied at install), and a starter that throws.
  - **`RampSpec.onRamp` returns `NONE`** in both services: a queued ramp doesn't cancel the active one at enqueue.
    The old ramp keeps running and is `replaced` only when the new one is installed (step 3 above).
  - Hue's snapshot has no family (PLAN 6.6), so the default gives `NONE`: a snapshot during a ramp captures the
    lights mid-fade (was question 13b; default, accepted by the owner 2026-12-15; documented in `docs/API.md`).
    Restore is in
    `lighting` and so cancels the ramp `overridden` (PLAN step 9's cancellation rule; was question 13a).
- `default Optional<Duration> settleTimeout()`, empty meaning the queue's 3 s (D13). It is read where
  `DesiredTracker` uses `QueueConfig.settleTimeout`. It lands early, in 9s.

**`CommandLedger` gains** (its supersession methods were "provisional until D13"):
- `cancelRamp(ResourceId, CancelReason, CommandId by)`: one queue lock, idempotent. Used for effects across
  resources: all-off, overlapping Hue groups, a Sonos member's volume write, and a member's outside change or pause
  (2.4).
- `markRebase(ResourceId, CommandId rampId, ResourceId member, CommandId nudge)` and `clearRebase(ResourceId,
  CommandId rampId, CommandId nudge)`: for a Sonos nudge on a member (2.4). The rebase itself is not on the ledger:
  `RampLink.rebaseRamp` is package-private, because its settle stamp can only come from the queues (2.4).
- `cancelRamp` takes an optional `olderThan` sequence: an overlap cancel (Hue or Sonos) cancels only a ramp whose
  acceptance sequence is lower than the installing ramp's, so two overlapping ramps installed at once cancel only
  the older, never both (2.4).
- `Optional<RampView> ramp(ResourceId)`: read-only, from the published view.

`CommandLedger.startRamp` is **not** added (the queue installs the ramp in `finish()`). Every ledger method takes
one queue lock and holds no other queue lock while it does; a caller may hold Sonos device locks, which rank above
the platform's (2.5).

**Ids and lifetimes**
- `CommandQueues.sequenceOf(id)` and `live(id)` also search the published `RampView`s. So `GET /v1/commands/{id}`
  shows a ramp as `running`. For a ramp, `sequenceOf` returns its acceptance sequence.
- A Sonos point calls the applied ledger's sequence overloads, `newerApplied(member, VOLUME, seq)` and
  `recordApplied(member, VOLUME, seq)`, with `seq` the member's own base sequence from the `RampView` (2.4).
- A running ramp outlives the 10-minute outcome TTL, which only starts at its final outcome.

**Shutdown.** `ServiceLifecycle.stop()` gains a first step after the watchdog: `RampRunner.stop()`, in this order:
1. it sets the runner's `stopped` flag (volatile) **first**, and cancels its scheduled wake. From then on no point is
   issued, and `finish()` refuses to install (step 2 above);
2. for each queue with a ramp, it takes the queue lock with a bounded `tryLock` (the queue drain's own per-queue
   patience), and under it drops every queued point (`STEP`, `END` and `HOLD` alike), settles the ramp command
   `abandoned` (exactly as a running command is at shutdown; was question 12, default, accepted by the owner
   2026-12-15), and publishes the emptied slot, which clears the `ramp` member;
3. a queue whose lock it can't take in time is left to `queues.shutdown`. Either of its two paths ends the ramp:
   - **the lock is still stuck:** `PublishedView.abandon` takes the view, and `settleAll` settles its ramp
     `abandoned` and discards its points (above);
   - **`abort()` gets the lock after all** (the holder let go between `stop()`'s `tryLock` and the drain):
     `dropLeftovers()` abandons the ramp slot as well as the running and queued commands: it settles the ramp
     command `abandoned`, drops every queued point, empties the slot, and publishes it, which clears the `ramp`
     member. `settleWhatIsHeld`, run by a holder that resumes after abandonment, does the same through the same
     `dropLeftovers()`, so no path leaves a ramp without an outcome.

Only then do the queues drain, so no point is enqueued during the drain. A ramp command still running its executor
when `stop()` runs is settled `abandoned` by `finish()`, so no ramp is installed after `stop()`.

**Optional in the starter.** The starter builds `RampRunner` only when the service supplies a `RampPacer` bean (a
conditional bean), and `ServiceLifecycle` skips its step when there is none. So 9b2 merges with no service
changed, and each service turns ramps on in 9c or 9d by supplying its pacer.

**Wall clock.** `startAt` and the state's `startAt` and `endAt` are wall instants that clients read and send.
`RampClock`, in the platform `command` package, converts a `startAt` into a ticker reading once, in the executor:
`startTick = nowTick + (startAt − clock.instant())`. Every later wait is on the ticker. `RampClock` is added to the
named wall-clock owners in each `WallClockArchitectureTest` (platform-core's list), and ADR-0027 gains a dated
amendment. No other owner is added.

**Architecture.**
- platform-core's layers gain `ramp`, below `command`, which may use only `java..`.
- **Who builds `RampRunner`.** The starter's auto-configuration builds it, as a conditional bean present only when
  the service supplies a `RampPacer` (2.3). So the rule is split:
  - the starter's architecture test: only its auto-configuration package constructs `RampRunner`;
  - `ServiceRules`, for every service: no class constructs `RampRunner`, and only the `config` package may declare
    a `RampPacer` or `RampWatch` bean or depend on `RampRunner` (beside the existing `CommandQueues` rule).
- `ResourceQueue` is near its size limits, so the lane and the slot logic go in a package-private `RampLane`.

### 2.4 Cancellation, supersession and rebase

| Event | Effect on an active ramp | Where |
|---|---|---|
| A later command of the ramp's family on the same resource (Hue `on`, `off`, `toggle`, `light`, `recall`, `restore`; Sonos `set-volume`) | `cancelled overridden`, `byCommandId` | `onRamp` default, at enqueue |
| A new ramp on the same resource | `cancelled replaced` when the new ramp is installed (the old one keeps running while the new one waits in the queue) | `RampSpec.onRamp` is `NONE`; `finish()` replaces |
| `DELETE …/ramp` | `cancelled deleted` | `RampCommands.cancel` (2.9) |
| Hue `all-off` | `cancelled all-off` on every group, before its sweep | `AllOffRunner`, `ledger.cancelRamp` per group |
| A Hue lighting command on an overlapping group | `cancelled overridden` on each overlapping group, when the command starts | `HueExecutor`, from `current.overlap()` |
| A Hue ramp installed on an overlapping group | `cancelled replaced` on the **older** only, by acceptance sequence: two overlapping ramps installed at once never cancel each other | `HueRampStarter` returns the overlaps in `RampStart`; `finish()` calls `ledger.cancelRamp(…, olderThan)` for each after its own lock is released. **Arbitration is by acceptance sequence in both directions** (Codex, PR #129): at install, `finish()` reads the published `RampView`s of the overlapping groups, lock-free; if any overlapping ramp is **newer** (accepted later) and already installed, this ramp does not install and ends `cancelled replaced`, `byCommandId` the newer one. So a delayed older ramp that installs after a newer one never leaves both running. This holds under any interleaving because of two orderings: the newer-ramp check and the install happen in one critical section of the installing ramp's queue, and a ramp's post-lock `cancelRamp(…, olderThan)` on an overlapping group runs only after its own `RampView` is published (a volatile write). So either the older ramp's check sees the newer one and does not install, or the older one installed first and the newer one's later `cancelRamp` finds and cancels it. Test: older accepted, newer installed first, then older's `finish()` |
| Sonos `volume/up`, `volume/down` on the ramp's room or a member | `REBASE`: the same curve from the nudged level to the same `endAt`; `thenOff` kept (O2). A nudge that reaches or passes `to` leaves no points before the end. A nudge on a member rebases too (was question 6, default (b), accepted by the owner 2026-12-15). | below |
| Sonos `set-volume`, `group-volume` or a play with `volume`, on the ramp's own room or on a member | `cancelled overridden`, `byCommandId` the command, at acceptance (the slot is free at once) | `onRamp` on the spec (own room: `SetVolumeSpec` by family, `GroupVolumeSpec` and `PlaySpec` with a volume by their own `onRamp`) and the runners, through `SonosRamps.covering(player)` and `ledger.cancelInstalledRamp(…, by)` (member) |
| Sonos `pause` on the ramp's room or a member | `cancelled paused`; a Hue fade that liminal started separately is untouched (O4) | `TransportSpec.onRamp` (own room) and the covering lookup (member) |
| Sonos `playpause` | `cancelled paused` only if it pauses: what it does depends on the transport state when it runs, so `TransportRunner` cancels the ramps of the room and of every room that tracks it after the pause lands. A `playpause` that resumes leaves the ramp (a fade-in installed while paused goes on) | `TransportRunner.commanded`, `SonosRamps.cancelAll` |
| Any stop, pause or source switch on the ramp's room, from the Sonos app or a stream drop | `cancelled paused` | `SonosRampWatch`, once the transport **settles** in `PAUSED_PLAYBACK`, `STOPPED` or `NO_MEDIA` after the watch has seen the room `PLAYING` (owner, 2026-12-17: `PLAYING` to `TRANSITIONING` alone is not a stop, because Sonos reports `TRANSITIONING` at the track changes of a queue and a wind-down over a playlist must survive them; `PLAYING`, `TRANSITIONING`, `STOPPED` cancels), or when the **source** changes while `PLAYING` (owner, 2026-12-17: the loaded media, `AVTransportURI`, or the source a queue was filled from, never the current track, so the next track of the same queue keeps the ramp and a new source cancels, even through a `TRANSITIONING` in between); never on a state alone, so a ramp installed while its stream is still starting (`TRANSITIONING`, `STOPPED`) is not cancelled. A drop cannot be told from a user stop (probe 4, PLAN 5.6), so both cancel (owner, 2026-12-16). `source` is not enough for a switch: radio to radio keeps it `radio` |
| The same, on a member | `cancelled paused` | `SonosRampWatch` on the member's report returns a deferred cancel; `ledger.cancelRamp` runs **after the member's queue lock is released** |
| Outside Hue change: `on: false`, an `activeScene` appearing, or brightness outside the band | `cancelled external-change` | `HueRampWatch` (2.6) |
| Outside Sonos volume change, on the ramp's room or a member | rebase (owner, 2026-12-15, was question 7; this changes PLAN's wording, which said cancel). A volume inside the band of the last two values sent is the ramp's own. | `SonosRampWatch`; for a member, deferred as above |
| A Sonos ramp installed on a room whose group overlaps an active ramp's group | `cancelled replaced` on the older, by acceptance sequence (`olderThan`, as for Hue); checked at install and at every point (was question 27, default, accepted by the owner 2026-12-15) | `SonosRamps` |
| Device offline, gone | 2.8 | |
| A Sonos group that is not the rooms the ramp tracks (a room joined or left) | `cancelled external-change` at the next point or end, before anything is written, so no room the ramp never read is ramped. This holds for a ramp that goes nowhere and pauses (`thenOff`) too, and for a pause that is tried again; past the commit point (`PAUSING`) a ramp cannot be cancelled, so the retried pause is not made and the ramp ends succeeded | `VolumeRampRunner` |
| A Sonos ramp's pause tried again after it did not answer | not made if the room was seen `PAUSED_PLAYBACK`, `STOPPED` or `NO_MEDIA` since the first try went out (it landed, or the user stopped or played the room since): the platform tells the watch of such a report in the `PAUSING` phase through `RampWatch.onPausing`, which notes it in `RampStops`; the end checks the group and the override and pauses under one hold of the topology lock | `VolumeRampRunner`, `RampWatch.onPausing` |

**What a queued ramp command meets** (not yet started):
- It is in its family. It covers nothing and depends on its own family, because it reads `from` at run time. So
  earlier commands run first, and the queued ramp never supersedes them.
- Hue `off`, `all-off` and `recall`, and Sonos `set-volume`, cover a queued ramp. Their `covers` gains `RampSpec`.
  A partial `light` doesn't cover one.

**The ramp's own end (`ENDING`).** Taking the `END` point sets the phase to `ENDING`, under the queue lock. In
`ENDING`:
- the runner does not ask the watch at all (the built behaviour of "silent in `ENDING`"), so the watches don't
  cancel for the end the ramp itself makes: Hue `on: false` (the off call) and a Sonos change to
  `PAUSED` or `STOPPED` (the `thenOff` pause) are expected, not outside changes;
- a Hue brightness inside the window of aims that may still be reported (2.6), or a Sonos volume inside the band
  of the last two values sent, is still the ramp's own;
- a nudge does not rebase: there is nothing left to rebase. It is applied as usual, and the ramp still pauses.

**Rebase without a false `overridden`.** A point checks `newerApplied(member, VOLUME, base(member))` before it
writes a member. A nudge is a newer write, so the ramp must learn of it without reading it as an override.
- **A base sequence per member.** `ActiveRamp` keeps `base(member)`, the sequence the ramp's writes to that member
  record and compare against. Every member starts at the ramp command's acceptance sequence, and a rebase raises
  **only the nudged member's** base. (A single base raised for the whole group would hide a `set-volume` accepted on
  another member between the ramp and the nudge: the ramp would then write over it, R3.)
- **The ramp's own room.** A nudge there and the ramp's points share one worker, so no point can run between the
  nudge's write and its result. `onRamp` answers `REBASE` (don't cancel), and **`finish()` rebases** in the nudge's
  own critical section, from the `Succeeded.applied` volume: it replaces the `RampPlan` and raises the room's base
  to the nudge's sequence. A failed or dropped nudge changes nothing. No mark is needed.
- **A member.** The nudge runs on the member's worker, beside the ramp's points on the ramp room's worker, so a
  point can run between the nudge's write and the rebase. So:
  - (Built differently from the draft: the queue marks the nudge when its worker takes it, and at install, see
    "Decisions from the review of 9b2" below.) `VolumeRunner` marks the rebase through `ledger.markRebase(rampResource, member, nudgeId)` **before it takes W**
    (it holds T read and V, which rank above the queue lock, 2.5). Marks are keyed by the nudge's command id, so
    two nudges never share or clear each other's mark.
  - A point that finds a newer write on a member with a mark for that member **skips that member** and does not
    cancel.
  - On **every** outcome of the nudge, after the member's queue lock is released, the member's queue runs one
    follow-up through the ledger. It finds the ramp with a **lock-free scan of the published `RampView`s** for one
    holding a mark with the nudge's id (no ramp holds it: nothing to do), then takes that ramp queue's lock: on
    success `rebaseRamp`, with the units from the nudge's `Succeeded.applied` volume (replaces the plan, raises that
    member's base to the nudge's sequence, removes the mark); on failure, a throw, or a drop, `clearRebase` (removes
    the mark only). The
    follow-up is queued in the member's settle path, not in `VolumeRunner`, so a throwing runner still clears it.
  - **Expiry as a backstop:** a mark older than the queue's `max-run` plus 30 s, on the ticker, is removed by the
    next point that sees it, and the member is then judged by its base as usual. A leaked mark can delay an
    `overridden` by that long, never forever.

**Decisions from the review of 9b2 (2026-12-15).**
- **No mark outlives a nudge, and nothing it should apply is lost (PR review).** A nudge's follow-up and the install's
  are one follow-up, `RampLink.followUp`, gated by the mark on the ramp's queue (`rebaseRamp` and `clearRebase` both
  take the ramp's id, so a replaced ramp keeps its marks): rebase to what the nudge applied, or give the mark back.
  Whichever comes first acts and the other finds no mark. A nudge that succeeded with a value leaves its result in
  `RampLink` (written under its queue's lock, before that queue publishes, kept for the liveness limit). After the
  ramp is published the install, off the lock, (1) reads each member's nudges again and marks one that started late
  (`markIfPending` re-reads under the ramp's lock), and (2) gives each marked nudge that is no longer queued or running
  the follow-up. A nudge that never ran (superseded, merged, dropped) releases its mark in a step that is always
  deferred and looks at the ramps only then. A follow-up that reaches the ramp late never rolls it back: the ramp keeps
  the settle stamp of the newest nudge it rebased to (`ActiveRamp.rebaseFrom`; one global counter in `RampLink`, taken
  under the settling queue's lock before it publishes, so it orders nudges by when their writes reached the devices,
  not by when they were accepted, and one number covers every member), and a nudge that settled earlier only gives
  back its mark and raises the base (by acceptance sequence). Every rebase carries its stamp in the ledger call itself
  (a nudge's from its settled record, a report's taken when it is judged, under the reporting queue's lock), so a
  record pruned meanwhile cannot make a late rebase unordered, and `ActiveRamp.rebase` is private. Neither side holds two
  queue locks. **For 9b3/9d:** `SonosRampWatch` must not return `Rebase` for a member while that member holds a live
  mark (`RampView.liveMark`): a late Sonos event that carries a level from before the nudge would otherwise get a
  newer stamp than the nudge's own follow-up and outrank it. A swept ramp command (supersession)
  also ends with any cancel mark already recorded and leaves no pending entry, so a re-post is a fresh command.
- **A mark is made when the worker takes the nudge, not at intake.** `ResourceQueue` marks a rebase-kind nudge in
  `runNext`, before it executes, and gives the mark back on **every** outcome in the settle path (merged,
  superseded, dropped stale, failed, thrown, dropped at shutdown), so a nudge that waits in a queue keeps no mark
  and a nudge that never runs leaves none. Two nudges on one member keep separate marks. A nudge accepted while the
  ramp resolves is covered at install: for each member the ramp's base is set to the member's latest applied
  sequence, and any rebase-kind nudge still queued or running on that member (read from the member queue's
  published view, lock-free) is marked then.
- **A nudge on the ramp's own room that finishes while a ramp waits to start does not rebase that ramp**: the
  pending ramp keeps its explicit `from`. There is no same-queue pending rebase.
- **Deferred and ledger effects act on the ramp that was judged**, by id: `cancelInstalledRamp`, `rebaseRamp` and
  the follow-ups carry the ramp's command id and do nothing if another ramp is installed by then. A nudge rebases
  only if its own mark was still there.
- **A cancel mark wins over every other end** of a pending ramp command (the starter's failure, a stop, the
  shutdown drop): the command ends `cancelled` with the mark's reason.
- **A ramp past its commit point is never replaced.** A ramp that reaches install while the resource's current
  ramp is `PAUSING` (or `ENDING` with its end taken) does not replace it: the new ramp ends `failed`, 409
  `conflict`, `reason: ramp-ending` (the answer `DELETE` gives), and the committed ramp goes on to its own
  outcome. `DELETE` with no key during `PAUSING` first cancels the pending ramps, then answers 409.
- **A committed ramp whose device goes offline or gone still ends.** Past `endAt` + 60 s, or when the device has
  gone, a `PAUSING` ramp is settled `failed` (`ramp/pause`) with its last problem; an `ENDING` one fails
  `ramp/end`, as before.
- **A sweep by a command cancels only the ramps accepted before it** (`all-off`, a zone overlap, a member
  pause): the limit is the sweeping command's sequence, so a ramp posted after `all-off` survives.
- **END retries are spaced:** after an `END` that did not land, the next try is at least 250 ms later.
- **A noop ramp** (it goes nowhere) is not paced: the runner issues no `STEP` for it and waits for `endTick`; its
  `END` makes no device call unless `thenOff`.
- **The runner never waits for a queue lock**, not even to end a ramp: ending is tried with a zero-wait lock and a
  miss is retried at the next wake. A wake that is asked for during a pass is never replaced by a later one.
- **An idempotent re-post is answered before the offline and full checks**, with 202 and the existing id.
- **A point is refused after `stop()`**, under the lock, so a stopped runner can never leave a point behind.

- **A retried `END` keeps a committed ramp committed** (third review, 2026-12-15): taking the end again for a ramp
  already in `PAUSING` leaves it there, so `DELETE` still answers 409, a nudge still does not move it, and a failing
  retry ends `ramp/pause`. The executor of such an `END` goes straight to the pause (step 9b3).
- **A ramp is not installed over one whose end is taken** (`ENDING` or `PAUSING`): it fails `conflict` /
  `ramp-ending`.
- **A member's base is what the starter saw.** `RampStart.memberSequences` records each member's newest applied
  sequence when the starter read its level (`CommandLedger.appliedSequence`); at install the base is raised to that
  value only. **The starter reads `appliedSequence` before it reads the members' levels** (9b3/9d requirement): a write
  that lands between the two reads is then above the sequence and is found, where the other order would fold it into the
  base and write over it silently. A member the starter records no sequence for counts as seen up to the ramp command's
  own sequence, and the install's reconcile (below) uses that as its floor. A write applied after the read, and no longer queued, is an override the next point finds; one still
  queued or running is marked and rebases. The nudges still to land are read first. `appliedSequence(resource)` counts a
  write recorded on the resource from another resource's command too (`recordApplied` raises the target queue's
  counter), so a group write to a member is never mistaken for a newer override.
- **The install reconciles the whole window (Codex, 2026-12-15).** After publishing, the install also marks and follows
  up each nudge that settled on a member with a value, moves a ramp of the family and has a sequence above what the
  starter saw (or above the ramp command's, for a starter that recorded none), and that was neither pending at the read nor marked: a nudge accepted and settled entirely between the
  read and the publish. A rebase whose settle stamp is not newer than the ramp's last does nothing, so repeating one is
  harmless.
- **The runner never needs a pacer slot to end a ramp (Codex).** A noop ramp's `END` is issued without `pacer.choose`,
  whatever the budget. An `END` that did not land fails the ramp when its 60 s grace lapses (`endTick` + 60 s) on the
  runner's wake, with no point needed: `RampLane.failExpiredEnd` re-checks under the lock that nothing is in flight.
- **Shutdown fences the running point even when the lock is stuck (Codex).** `Settler.settleAll`, from the abandoned
  snapshot, fences a running `RampPoint` without recording an outcome for it.
- **A wait answers with one consistent status (Codex).** `OutcomeStore` reads the status again once the ramp is known to
  be installed, in the wait and at its deadline, so `202 running` is never sent as `queued`.
- **`DELETE` holds a glide with a point running (Codex).** A point taken and running, not yet reported,
  may have set a long transition the ramp has not seen, so a gliding ramp deleted then queues the `HOLD` as well (the target is the ramp's
  level at the `DELETE`). Only a point that has been taken and is running counts: one still queued is fenced
  and dropped, and sent nothing.
- **A mark names its ramp**: `markRebase(resource, rampId, member, nudge)` marks only if that ramp is installed and
  has the member, and a rebase checks the same. Every ramp that holds a mark for a nudge is followed up and cleared,
  and a throw while the nudge moves its own ramp never skips the follow-up.
- **A cancel mark wins when a ramp command is dropped before it starts**, whether stale (a ramp command may not
  declare `staleAfter`) or failed to begin, and its pending entry is removed so a re-post is a fresh command.
- **The stuck-lock fallback counts its ramp out** of the runner's installed counter once, whether or not the holder
  resumes, and a wait whose deadline fires after the install answers started.

**Member effects run outside the member's lock.** A Sonos report arrives on the member's queue, under the member's
queue lock, and one queue lock is held at a time. So `SonosRampWatch`, for a member, returns a deferred action, and
`ResourceQueue.onReported` runs it through `ledger.cancelRamp` or `RampLink.rebaseRamp` **after** releasing the
member's lock. The same holds for a member's `pause`: `TransportRunner` calls `ledger.cancelRamp` with no queue lock
held.

### 2.5 Lock, queue and limiter interplay

- **Ordering.** Every point runs on its resource's worker. A user command enqueued after a point runs after it. A
  user command that cancels the ramp removes the queued point, if any, under the same lock.
- **Sonos point** (`VolumeRampRunner`, beside `GroupVolumeRunner`):
  - T read, timed at the relative 5 s limit;
  - the room's current group, read from the topology at **each** point (was question 26, default,
    accepted by the owner 2026-12-15);
  - V(coordinator), then W(member) for each member in turn;
  - `newerApplied(member, VOLUME, base(member))`: a newer write with no live mark for that member cancels the ramp
    `overridden` (through `ledger.cancelRamp` after the point ends) and skips the member; with a live mark it only
    skips (2.4);
  - `SetVolume(min(value, cap))`, then `recordApplied(member, VOLUME, base(member))`.

  It is the group-volume sequence without the sweep and await: the ramp already swept at start. Fixed-volume
  members are skipped. The value is resampled at send time: the curve's level at now, not at the planned tick, so a
  point delayed behind T write doesn't drift.
- **Sonos end, in two lock scopes.** The `END` point:
  1. writes `to` under T read, V and W, as a point does;
  2. if `thenOff` is set, pauses the coordinator under T read and C, as `TransportRunner` does, with the same
     800/701 re-read and retry.

  Between the two scopes the worker takes the queue lock (holding no device lock) and decides:
  - the ramp was cancelled meanwhile (a member's `set-volume`, a `pause` on a member, `DELETE`): the pause is
    skipped, and the ramp's outcome is that `cancelled` (already settled by the cancel);
  - otherwise it sets the phase to `PAUSING`, **the commit point**, and releases the lock. A nudge that arrived
    doesn't rebase (`ENDING`). From the commit on, `cancelRamp` on the ramp is a no-op, so the outcome is
    `succeeded` when the pause lands, or `failed` (`ramp/pause`) when it fails past `endAt + 60 s` (2.8). A later
    cancel's own command still runs as usual.

  A command enqueued on the ramp's own room runs after the `END` point, so it can't fall between the scopes.
- **Lock order** is unchanged: T, then C or V, then W, then the state lock, then the platform's. `finish()`'s
  install, `cancelRamp`, `markRebase`, `rebaseRamp` and `clearRebase` take one queue lock, never two. `markRebase`
  is called with T read and V held, which the order allows. `SonosRampWatch` runs inside `onReported` under the
  queue lock, as a pure hook, and its member effects run after that lock is released. The link thread already holds
  `StateLock` there, which ranks above the queue lock, so no new edge is added.
- **Hue point.** One `PUT grouped_light/{id}` through `BridgeClient.putGroupedLight(id, Supplier<JsonNode>,
  deadline)`, a new overload like `putLight`'s. The body is computed when the call is sent: `{on?, dimming,
  color_temperature?, dynamics.duration}`. It takes one group-class slot at the limiter, like any command.

### 2.6 Hue: device transitions, stepped calls and the bridge-wide budget

- **`HueRampPacer`** owns the ramp share of the limiter (PLAN):
  - **at most one Hue ramp call is in flight bridge-wide.** A point counts as in flight only from its
    `BridgeLimiter.acquire` until its call ends, not from enqueue. A point that reaches `acquire` while another ramp
    call holds the budget is skipped (the next resample covers it). So a ramp whose queue is blocked behind a slow
    user command holds no budget, and the other ramps keep going;
  - a point is issued only when `BridgeLimiter.quiet()`, a new read-only method, says no ticket is waiting in the
    line. The scheduler thread calls it, so it is **lock-free**: the limiter keeps its waiting count in a volatile
    field (or `AtomicInteger`) written under its own lock, and `quiet()` only reads it. A stale answer costs at most
    one slot, which the budget rule already allows;
  - active ramps are served round-robin.

  So ramp calls run at most one a second, and a user command waits at most one slot behind a ramp call.
- **Resampling.** When a ramp gets its slot at time `now`:
  1. `next` = the later of `now + interval` and the ramp's next point after `now`, where `interval` is the measured
     time since this ramp's previous call, at least `N × 1 s` (`N` = the active Hue ramps);
  2. `next` is capped at `now + MAX_TRANSITION_MS` (chords) and at `endTick`;
  3. the call aims at `unitsAt(next)`, with `transitionMs = max(500, next − now)` (the Hue floor, 2.2).

  So:
  - a dense head (cubic's first minutes) is sent every `N` seconds or so, as short glides that stay on the curve;
  - when user commands take slots, the measured interval grows, and each glide lengthens to match, so the light
    doesn't stall at a target before the next call;
  - a sparse tail (minutes between levels) is sent once per level, as one long glide;
  - a gap longer than the bridge's maximum becomes consecutive chords;
  - points that get no slot are skipped, never queued;
  - the call that reaches `endTick` aims at `to` exactly, with the time left.

  `docs/API.md`'s "Ramps" section states the step size this gives: about `N` seconds per call with `N` ramps, longer
  while user commands are busy.
- **On and off.**
  - A ramp that starts with the group off and `from` omitted starts at 0. Its first call sends `on: true`.
  - A ramp with an explicit `from` that starts while the group is off sends `on: true` at `from` on its first call,
    with a 0 ms transition, then follows the curve.
  - **`on: true` is sent until it lands** (R2). A ramp that starts with the group off sets `onPending`. Every call
    carries `on: true` while `onPending` holds, and `pointDone` clears it only when a call carrying it succeeds. So a
    first call that fails, or is skipped by the budget, doesn't leave the ramp sending brightness to lights that are
    off. Once it has landed, no call sends `on` again.
  - `to = 0` and `thenOff` send `{"on":{"on":false},"dynamics":{"duration":3000}}` at `endTick` (liminal's 3 s).
  - `thenOff` with `to > 0` sends the same off call after the last call lands.
- **Device transitions versus steps.** Every Hue call is a device-side transition aimed at a point on the curve, so
  there is never a visible step. Sonos has no transition, so it steps at each level crossing (liminal's behaviour).
- **`HueRampWatch`**, a pure hook on each group report. It is **inactive until the first call lands**
  (`watchArmed`, R1): before that the lights are still as they were (perhaps off), and nothing they report is an
  outside change. Once armed:
  - cancels on `on: false` before `ENDING`, but only once a report has shown `on: true` since the ramp armed
    (`seenOn`). A stale merged event from before the first call landed can then never cancel the ramp;
  - cancels on an `activeScene` appearing;
  - cancels on a brightness outside `[low − band, high + band]`, where `band` is 2 % or 3 units, whichever is larger
    (was question 25, default, accepted by the owner 2026-12-15), and `low` and `high` are the lowest and highest of
    the aims that may still be reported (`AimHistory.reach`, changed 2026-12-18, below).

  **The window is in time, not in calls** (hardware check 2 of step 9f, 2026-12-18). The bridge reports a transition's
  target at once, and then, while a long transition runs, in-flight values from part-way through it, which can lag by
  up to a whole glide: a wake ramp (a call a minute, each gliding a minute) was cancelled as `external-change` when the
  third call landed, by a report of the second glide still near its start, which the old pair of the last two aims no
  longer covered. The ramp keeps the aims that landed, each with the tick its glide ends and the length of its
  transition (`AimHistory`). **Each aim stays reportable for its own transition (at least 3 s,
  `AimHistory.MIN_REACH`) after its glide ends**: a report may lag by up to one glide. That time is fixed when the aim
  lands, so an aim that is no longer reportable never becomes so again, whatever calls follow (a later, longer glide
  does not widen the window back). At a report the window is every reportable aim and the aim before each (where
  its glide began, though that aim may itself be reportable no longer), the last aim landed (where the lights rest), the
  level before the ramp if the first aim the ramp ever made is reportable and nothing was dropped, and every aim in doubt (sent and not yet landed, as before).
  For a wake ramp that is the glide in progress, the one before it and the one before that (at a glide's end), so a
  value from two glides ago is an outside change; for steps of about a second each aim is reportable for 3 s, so a
  Hue-app change away from the curve is as visible as before. Each call's transition is the one it asked for
  (`PointApplied.transitionNanos`), not what is left of it when the result arrives. The history drops what is before
  the aim landed just before the oldest reportable one, which is never needed again, and notes that it has dropped
  something so the level before the ramp is not mistaken for the aim before the first one kept. Nothing reportable is
  dropped, so it holds at most one aim per call that fits in a transition (the bridge limiter spaces calls at least a
  second apart). The watch reads the ticker as the report arrives.

  Sonos judges a report by a two-aim band (`WatchBand.low` and `WatchBand.high`; a stepping device has no
  transitions): the last two aims that landed, with one addition (F9-1), **the before span covers every tracked
  room.** A ramp has a before span, the lowest and highest level any tracked room had before it
  (`RampStart.beforeUnits` and `beforeHigh`; one level, as for Hue, when there is one resource). A speaker's report
  can lag the start write, and every report republishes every room, so each tracked room may still show its old level
  after the start lands. The Sonos starter takes the span over the room's own frozen level, each other tracked
  room's last published level (read after the applied sequences; tolerance only, never a base to ramp from) and the
  ramp's `from`. The span is in the band before any aim has landed and while the only aim that has landed is still
  reportable (`AimHistory.Landed.reportableAt`, the rule above: at least 3 s, and a Sonos transition is 0, so 3 s
  after the start write lands). It ends when a second aim lands or that reach lapses, whichever comes first, so a
  slow ramp (a point every twenty minutes) does not tolerate an outside change for the whole wait. After that a level
  outside the last two aims rebases the ramp. `WatchedAims` and `AimHistory.reach` widen by both ends of the span in
  the same places they widened by the one level.

  A scheduled ramp's `from` is fixed when it is accepted; a volume change before its start is overwritten by the start
  write (the ramp does not rebase before it has called the device).

  The window also absorbs the bridge's one-second event merging.
- **D23** (lands early, in 9s):
  - `GroupState` and `Lighting` gain `mirek` (Integer): the rounded mean of `color_temperature.mirek` over the
    group's lit lights whose `mirek_valid` is true, from the bridge cache, else null.
  - The value is **approximate**: lights in xy mode drop out of the mean, and each light clamps a request to its own
    `mirek_schema`. So `mirek` is **excluded from settle matching**: `desired.lighting.mirek` is shown, but
    `DesiredTracker` settles `lighting` on the other fields, and on the settle timeout. `docs/API.md` says the
    reported `mirek` is a mean that may differ from the one requested.
  - `LightSpec.desired` sets it, and `PutBodies` is unchanged.
  - `StateProjector` computes it. `docs/API.md` lists it.
- **Settle (D13, lands in 9s).** `LightSpec`, `OnSpec`, `OffSpec`, `RecallSpec` and `AllOffSpec` return
  `settleTimeout = min(transitionMs + 3 s, 60 s)` when they carry a transition (was question 23, default,
  accepted by the owner 2026-12-15; finally set after the mid-transition read probe). ToggleSpec and RestoreSpec follow the same rule (9s review,
  2026-12-15).

### 2.7 Desired and reported during a ramp; the `ramp` member

- `ResourceState` gains a fourth member, `ramp`. It is platform-owned and additive. In the schema and `openapi.json`
  it is **required and nullable**, like `desired`: always present, `null` when there is no ramp.

  ```json
  {"reported":{…},"desired":null,"pendingCommandId":null,
   "ramp":{"commandId":"…","rampKey":"dusk-1","curve":"cubic","from":60.00,"to":0.00,"mirekFrom":222,"mirekTo":500,
           "durationMs":2100000,"startAt":"…","endAt":"…","thenOff":true,"state":"running",
           "failures":0,"lastProblem":null}}
  ```

  - `state` is `scheduled` (before `startAt`), `running`, or `ending` (the `END` point taken).
  - `from` and `mirekFrom` are always the **resolved** values.
  - After a rebase, `from`, `startAt` and `durationMs` describe the rebased curve, so re-posting the member as it
    stands resumes exactly (O10).
  - `failures` is the count of consecutive failed points, reset by a point that lands. `lastProblem` is the last
    failed point's problem type and `failedStep` (no detail, no device value), or null. A client can say "the fade
    is struggling" from them, as liminal does today.
- **Who writes it.** The member is computed only in the queue's `publish()`, from the slot. `DesiredTracker`'s
  `state(...)`, which rebuilds the resource state when a report arrives, **carries the current `ramp` through**
  unchanged, so a device report never erases it. A test drives a report during a ramp and checks the member stays.
- The member is removed when the ramp ends. The end is the ramp command's outcome event (was question 19, default,
  accepted by the owner 2026-12-15).
- **`reported`** stays the device's truth throughout. Hue merges events to about one a second per group, and Sonos
  sends one NOTIFY per change. That is the only per-point traffic clients see.
- **`desired`** for the family is untouched by points, and by the ramp command (`RampSpec.desired(before) = before`,
  like restore), so the deck shows `reported` gliding, not the end value. A user command queued during a ramp shows
  in `desired` as always.
- **`pendingCommandId`** ignores ramps, so a 30-minute fade never shows as pending.
- `EventCodec`, `platform-core/src/main/resources/schema/event-envelope.schema.json`, the starter's
  `StateController` and `PlatformOpenApi` change accordingly. Each service's `EnvelopeSchemaTest` gains a state with
  a ramp and a state with `ramp: null`.

### 2.8 A device offline mid-ramp

An `END` that did not land is tried again no sooner than 250 ms later (the runner's retry spacing), until it lands
or `endAt` + 60 s has passed (decided 2026-12-15).

Default, accepted by the owner 2026-12-15 (was question 11):
- The runner checks the resource's reported `online` before issuing a point. While it is false, no point is
  enqueued and the bridge or speaker sees no traffic. The schedule keeps running, because it is absolute.
- When the device returns, the next point is resampled onto the curve, so the ramp catches up instead of replaying.
- A point that fails (a device error, a timeout, or `lock-wait`) is not retried. The next point resamples. Failures
  are counted in `failures` and `lastProblem` (2.7).
- **The end must land.** If the `END` point fails, it is retried at the next slot until `endAt + 60 s`. After that,
  the ramp ends `failed` with the last problem and `failedStep: ramp/end`, or `ramp/pause` for a failed `thenOff`.
- An outage that outlasts `endAt + 60 s` ends the ramp `cancelled device-offline`.
- A resource that becomes `gone` ends it `cancelled resource-gone`.

### 2.9 Commands, 202 and the outcome of a long-running ramp

- **The ramp command** (`RampSpec` in each service; `HueSpec` and `SonosSpec` gain it in their `permits`):
  - name `ramp`; family `lighting` (Hue) or `volume` (Sonos);
  - depends on its own family; Sonos also depends on `grouping`;
  - `readsAtRunTime` true; never stale;
  - `onRamp` returns `NONE` (2.3).
- **Enqueue** answers 202 `{commandId, status: "queued"}` with `Location`, as every command does.
- **At run time** the executor (`HueRampStarter`, `SonosRampStarter`), with no device call:
  1. resolves `from` and `mirekFrom` from `before`, and checks the ramp limit (`conflict`, `reason: ramp-limit`; Hue
     8 and Sonos 16 active, default, accepted by the owner 2026-12-15, was question 3), a fixed-volume room
     (`conflict`, as
     today), `no-mirek`, and the limits that need state;
  2. converts `startAt` (`RampClock`);
  3. builds the `RampPlan`;
  4. returns `Outcome.Ongoing(RampStart)`, which `finish()` installs (2.3).

  A check that fails returns `Failed`, with `failedStep: ramp/start`. The command is `running` from install for the
  life of the ramp.
- **Final outcomes:**
  - `succeeded`: the end landed, `thenOff` included;
  - `cancelled` with `cancelReason` and, where a command caused it, `byCommandId`;
  - `failed`: it could not start, or the end failed (2.8);
  - `superseded`: still queued when a covering command came;
  - `abandoned`: the service shut down.

  Each emits one `command` event, at the end. Points emit nothing.
- **`Prefer: wait` on `POST …/ramp`** waits until the ramp has **started** (installed), at most N seconds (was
  question 9, default (b), accepted by the owner 2026-12-15):
  - installed: **202** with `status: "running"`, `Location` and `Preference-Applied: wait`;
  - failed to start: the problem;
  - superseded or abandoned: as the table for any command;
  - N passes first: the plain 202, without `Preference-Applied`.

  **The mechanism** is small and reuses what exists. `Prefer: wait` already parks in the `OutcomeStore`'s
  `Waiter`, which `finish()` wakes with `outcomes.wake()` after every critical section. The `Waiter` gains a
  **mode**:
  - **until started**, used by `POST …/ramp`: ready when the command's outcome is final, or when a published
    `RampView` holds the command (installed). The check looks for the `RampView` **explicitly**: the status alone
    can't tell a ramp whose executor is still resolving (`running`) from one that is installed (also `running`);
  - **until final**, used by every other command and by `GET /v1/commands/{id}`: ready only at the final outcome,
    as today.

  Install happens in `finish()`, which already calls `outcomes.wake()` (2.3, step 5), so no new latch or signal is
  needed. The rule lives in the `Waiter`, not in the web layer: `CommandResponses` in the starter only passes the
  mode and maps an installed ramp to the 202 above. It never waits for the fade. This is the
  one place a 202 carries `Preference-Applied`, so `docs/API.md`'s "Waiting: `Prefer: wait=N`" table gains a row
  for it ("a ramp that started: 202 `running` with `Preference-Applied: wait`"), beside the existing "N seconds pass
  first" row.
- **`GET /v1/commands/{id}` with `Prefer: wait`** on a ramp waits for the final outcome as for any command.
  `cancelled` answers 200 with the outcome, like `superseded`: being cancelled is not a failure of the request. The
  API.md table gains this row too.
- **Idempotence (O10).**
  - The same `rampKey` on the same resource, with an identical normalised body, while that ramp is queued or
    active: no new command. The answer is 202 with the **existing** `commandId` and its status.
  - The same key with a different body is a new ramp, which replaces the old one when installed (was question 18,
    default, accepted by the owner 2026-12-15).
  - After a restart nothing is known, so a re-post starts afresh, jumping to the right point when `startAt` is past,
    or applying the end state at once when the ramp should already be over.
- **`DELETE …/ramp[?rampKey=…]`** is synchronous (was question 10, default, accepted by the owner 2026-12-15).
  It makes no device call on its request thread.
  - It cancels the active, resolving or queued ramp on the resource and answers 200 with the ramp command's outcome
    (`status: cancelled`, `cancelReason: deleted`). A pending ramp (queued, or its starter still running) is marked
    cancelled and never installs (2.3, C5).
  - No ramp, or a `rampKey` that doesn't match, is 404 `not-found` with `reason: no-ramp`. An unknown resource is
    404 `unknown-resource`.
  - **A Sonos ramp past its commit point** (`PAUSING`, 2.5) can no longer be cancelled: `DELETE` answers **409
    `conflict` with `reason: ramp-ending`**, and the ramp ends `succeeded` when the pause lands. 409 rather than 200,
    because `DELETE`'s 200 means "cancelled, here is the `cancelled` outcome", and a client that wanted the fade
    stopped must not read success; `conflict` already means "the state doesn't allow this now", with `reason` saying
    which, so no new problem type is needed (D26). The music is pausing anyway, so a client loses nothing.
  - It **skips the 503 `device-offline` and 429 `queue-full` intake checks**: cancelling must work when the device
    is offline or the queue is full. A `HOLD` point does not count to the bound, like every point.
  - **The Hue hold.** If the last call's transition still has more than 2 s to run, `DELETE` enqueues a **detached**
    `HOLD` point, in the same lock scope as the cancel. Its target is fixed then (`unitsAt(now)` and the mirek, with
    a 0 ms transition), so the lights stop where they are. Being detached, it is not discarded because its ramp is
    no longer alive. It passes the limiter like any call, but not the ramp budget.
  - **A later command always beats the hold** (Codex, PR #129: C9). Every path that cancels a ramp also supersedes
    the detached holds it reaches, by the same rule: a later lighting command on the group itself, a Hue command on
    an **overlapping** group (the overlap cancel in `HueExecutor`, through `ledger.cancelRamp` on the room's queue),
    `all-off`, and shutdown. A queued hold is dropped. A running hold is covered exactly as a running point is
    (2.3, C7): its send-time fence re-reads a superseded mark after the limiter, and the superseding command waits
    for it through the completion barrier, before taking the limiter, so the later command's write lands last.
    Gated-worker tests: a hold queued behind a delayed worker, then a zone brightness change and a zone scene recall
    that finish first (the hold sends nothing, and the zone's values stand); a hold held at the limiter while the
    zone command runs (the zone's call lands last).
  - `RampCommands`, a platform helper used by both services' command classes, carries this.

## 3. The API

**Endpoints**

| Method and path | Service |
|---|---|
| `POST /v1/{kind:rooms|zones}/{key}/ramp` | hue-service, `HueCommandController.ramp` → `HueCommands.ramp` |
| `DELETE /v1/{kind:rooms|zones}/{key}/ramp` | hue-service, `HueCommandController.cancelRamp` |
| `POST /v1/rooms/{room}/ramp` | sonos-service, `SonosCommandController.ramp` → `SonosCommands.ramp` |
| `DELETE /v1/rooms/{room}/ramp` | sonos-service |

- **Intake order** for `POST` is each service's existing one: 503 if the device is known offline, 404 for an unknown
  key, 400 for the body, then 429 or 503 from the queues. The body is required: an empty body is 400, as for any
  required body. `DELETE` checks only the key and the `rampKey` (2.9), and 503 `shutting-down`.
- **Problems.** No new problem type (D26: the set is closed). Statuses used:
  - 400 `invalid-request`;
  - 404 `unknown-resource`, and 404 `not-found` with `reason: no-ramp`;
  - 409 `conflict`, at run time, with `reason: ramp-limit`, `fixed-volume` or `no-mirek`;
  - 429 `queue-full`;
  - 503 `device-offline` and `shutting-down`;
  - in outcomes, `device-error`, `device-timeout` and `rate-limited`, with `failedStep: ramp/end`, `ramp/pause` or
    `ramp/start`.
- **Configuration.** All keys are optional, so a rollback still starts on the new file (PLAN 4):
  - `home.ramps.max-duration` (4 h);
  - `home.ramps.max-lead` (1 h);
  - `hue.ramps.max-active` (8);
  - `sonos.ramps.max-active` (16).
- **OpenAPI.**
  - The four operations are added, with a typed `RampRequest` schema in each service's `openapi.json` through
    `HueApiSummaries` and `SonosApiSummaries`.
  - The outcome schema gains `cancelled`, `cancelReason` and `byCommandId`. The state schema gains `ramp`, required
    and nullable.
  - The drift test regenerates both files. `openapi-diff` reports additions only: advisory before v1.0.0.
- **`docs/API.md`:**
  - the four sections (`ApiDocumentationTest` fails without them);
  - `cancelled` in "Command statuses", with `cancelReason` and `byCommandId` beside `intoCommandId`;
  - the two new rows in the `Prefer: wait` table (2.9);
  - `ramp` under `GET /v1/state` (required, nullable, with `failures` and `lastProblem`);
  - `mirek` in Hue group state, as an approximate mean (2.6);
  - `ramp` in the command names;
  - a "Ramps" section: curves, cancellation table, rebase, restart and resume, the Hue budget's step size, the 500 ms
    floor per device, a Sonos `from` read from the addressed room, a snapshot during a ramp capturing the lights
    mid-fade;
  - "What clients must know": ramps don't survive a restart (watch `epoch` and re-post with the state's values),
    a restart with no client to re-post leaves devices part-way, and ramp points never appear in commands or events.
- **Pact.**
  - deck-adapter's message pacts gain one Hue and one Sonos state with a `ramp` member, and one with `ramp: null`.
    The consumer test asserts the mirror ignores it, and `MessageTestTarget` verifies it from a real `RampState`.
    This lands with the schema, in 9b1, since a real `RampState` exists there.
  - admin-app's REST pacts gain a `cancelled` outcome in `GET /v1/commands`. The provider must produce one from real
    code, which is possible only once a ramp can be created and deleted. So it lands in 9c (hue-service's provider
    state: post a ramp, `DELETE` it) and 9d (sonos-service's), not in 9b1.
  - liminal and CineLight become consumers from other repositories. Their pact files are committed to a new
    `pacts/external/` folder, verified by `HueExternalPactTest` and `SonosExternalPactTest` with
    `@PactFolder("pacts/external")` (was question 20, default (a), accepted by the owner 2026-12-15). CI's "delete
    `pacts/*.json`" step doesn't touch that folder.
  - **No `@IgnoreNoPactsToVerify`.** That annotation would let a provider test pass with nothing to verify, so a
    lost file would go unnoticed. Instead each provider test lands in the same PR as its first file: hue-service's
    with CineLight's pact (9h, which uses only existing endpoints, and so lands first and creates the folder), and
    sonos-service's with liminal's first file.
  - liminal's consumer pacts for `POST …/ramp`, `DELETE …/ramp`, the state message with `ramp`, and the `command`
    message for `cancelled` are written in liminal **before** 9c and 9d, committed here in those PRs, and verified
    by them. So the provider states for ramps are built with the ramps.
- **ADRs.**
  - ADR-0021 gets a dated amendment: the device-free curve math in `platform-core` and each service's `Scale` (the
    explicit refinement of D13, 2.2), the runner in the platform, points through the queue's internal lane. Its
    **Decision** is amended too, as a deliberate change: an outside Sonos volume change **rebases** the ramp (OD1),
    where the Decision says an outside change cancels; a Hue outside change still cancels.
  - A new ADR, "Long-running commands", for `Ongoing`, `Cancelled`, the point lane, the queue-installed slot in
    `QueueView`, and the `ramp` member. It takes the next free number: 0033 if step 8f's ADR-0032 has landed.
  - ADR-0027 is amended for `RampClock`.
  - ADR-0004 is amended for the `ramp` member.
  - `docs/H5-REVIEW.md` gains a dated note under D13 recording the refinement, and one under D23 recording that
    `mirek` is excluded from settle matching.
- **AGENTS.md** deliberate decisions are updated: the ramp lane, `cancelled`, the queue installing a ramp in
  `finish()`, the immutable `RampView`, per-member base sequences and the pending-rebase marks, the Hue band and
  `ENDING`, rebase, resampling, the budget held from `acquire`, the detached `DELETE` hold, ramps abandoned on
  shutdown, `mirek` outside settle matching, and the curve math in the platform with scales in the services.

## 4. Moving the clients

Both repositories are mothballed: no compatibility, no migration of saved data beyond what the owner re-enters.

### liminal

**The detailed plan is `docs/STEP-9G.md` (2026-12-23), which replaces this section where they differ.**

- **Delete:**
  - `FadeCurve`, `FadeStep`, `DuskLightFadeCalculator`, `DuskLightFadeStepCalculator`, `DuskLightFadeScheduler`,
    `HueFadeStepJob`, `HueService`, `HueChaosConfig`;
  - the Sonos cloud stack: `org.gregochr.sonos.LiminalSonosClient`, `SonosPlaybackService`, `SonosOAuthService`,
    `SonosEventService`, `SonosEventReplayGuard`, the webhook controller and subscription client, the refresh token
    in `PlaybackConfig`;
  - `SleepService`'s ramp loop and retry and its verification poll;
  - `AlarmJob.rampVolume`;
  - the `hue-java-client` dependency.
- **Add** a `homecontrol` package:
  - `HomeControlSonos` and `HomeControlHue`: `RestClient` on the JDK client, 2 s connect, overall deadline 12 s,
    `X-Client-Id: liminal`, `Prefer: wait=10`;
  - `HomeControlEvents`: one SSE follower per service, with `Last-Event-ID` resume and `epoch` tracking.
- **Settings:**
  - Sonos device ids become room keys (a coordinator room and its members), pinned in the services' config;
  - Hue grouped-light ids become room or zone keys;
  - the settings screens read `GET /v1/catalogue` from each service;
  - liminal keeps refusing a configuration that holds a zone and a room inside it, now by the catalogue's `rooms[]`
    and `zones[]` of each light, so its own Hue ramps never replace each other as overlaps;
  - the bridge IP, app key and Sonos OAuth go away.
- **Sleep:**
  1. Read the room's state. If its `playback` is `PLAYING`, **skip the stream post**, as liminal does today, so what
     is playing carries on with no audible restart (OD8). Else `POST /v1/rooms/{room}/stream {url, title,
     members, volume?}`.
  2. `POST /v1/rooms/{room}/ramp {rampKey: "sleep-<session>", curve: logarithmic|linear, to: 0, durationMs: minutes ×
     60 000, thenOff: true}`, with `from` omitted so it reads the room's current volume.
  3. Per Hue room: `POST …/ramp {rampKey: "dusk-<session>", curve: cubic, to: 0, mirekFrom: 222, mirekTo: 500,
     durationMs: (minutes + 10) × 60 000, thenOff: true}`, with `from` omitted (OD3), lasting the sleep ramp plus 10
     minutes and ending off (OD4).
  4. On Stop: `POST …/pause` and Hue `off`; each cancels its ramp.

  The lights now end off (O6). Any stop ends the volume ramp, whether a pause or stop in the Sonos app (O4) or a
  stream drop (they look the same on hardware, PLAN 5.6; owner 2026-12-16), and liminal doesn't restart the stream.
- **Wake:**
  1. Play with `volume: start`.
  2. `POST …/ramp {rampKey: "wake-<alarmId>-<firing>", curve: wake, from: start, to: target, durationMs}` on the
     Sonos room. `<firing>` is the alarm's fire time in epoch seconds, so a snooze's re-fire is a new ramp.
  3. Per Hue room, a `wake` ramp with the same `rampKey` from `start` to `target` brightness (today's
     `brightness% = volume%` mapping kept as liminal's choice, OD7). It glides (O3), lands on the same whole
     percents as the volume (2.2), and its first call turns the lights on.
  4. **Snooze and stop** `DELETE …/ramp?rampKey=wake-<alarmId>-<firing>` on each Hue room, and pause the Sonos room
     (which ends its ramp `paused`). A 404 `no-ramp` is fine: the ramp had ended. liminal never `DELETE`s a Sonos ramp
     (it pauses the room, here and on sleep's Stop), and a wake ramp has no `thenOff`, so a 409 `ramp-ending` can't
     reach liminal; if one ever did, it treats it as done (clarified 2026-12-15 in the review of liminal's pacts).
- **Progress:**
  - the UI's `sleep:progress` and `wake:progress` come from `state` events: the room's reported `volume` and the
    `ramp` member;
  - the "is it playing?" three states come from `playback` and `online`, where `online: false` means UNKNOWN;
  - liminal's "struggling" push comes from the `ramp` member's `failures` and `lastProblem`; "recovered" from
    `failures` returning to 0; "failed" from the ramp's `command` event.
- **Restart:** when liminal sees a service's `epoch` change during a session, it re-posts each ramp with the same
  `rampKey`, the state's original `startAt` and the resolved `from` and `mirekFrom` it last saw. liminal keeps these
  in memory only.
- **Tests:**
  - liminal's own tests use a fake service (JDK `HttpServer`);
  - its Pact consumer tests write `pacts/external/liminal-sonos-service.json` and `liminal-hue-service.json`,
    written before 9c and 9d (section 3);
  - the golden-fixture generator (section 5) runs against liminal's source at the pinned commit, and nothing is
    committed in liminal.
- Spotify sleep and wake: dropped (OD5).
- **Pact scope (2026-12-15, from the review of liminal's pacts).** Before 9c and 9d, liminal's pacts pin what the
  ramp work verifies: the ramp `POST`s (each service's, a restart re-post on each with a provider-supplied past
  `startAt`), Hue's `DELETE …/ramp`, the calls that end a ramp (Sonos `pause`, Hue `off`), the state message with
  and without `ramp`, and the `command` messages. They don't pin the `failedStep` of a failed mid-ramp point, which
  9c and 9d define per service. liminal's other calls (`stream`, `play`, `GET /v1/state`, `GET /v1/catalogue`, the
  event stream) get their consumer pacts in 9g.

### CineLight (`plex-webhooks`)

**The trigger source is CineFilm** (OD9). Plex is being turned off. CineFilm, the owner's movie server
(`~/IdeaProjects/cinefilm`), sends Plex-compatible webhooks in its phase 6 (`docs/engineering/foundation-plan.md`):
a POST in Plex's multipart `payload` format to `CINEFILM_WEBHOOK_URLS`, for `media.play`, `media.pause`,
`media.resume`, `media.stop` and `media.scrobble`. CineLight's `POST /plex` stays the intake, and its payload parsing
stays Plex's format.

**Dependency.** CineLight's move needs CineFilm's phase 6, and CineFilm sends no webhook yet. So 9h is built and
tested against **recorded Plex-format payloads** (multipart fixtures for each event), and goes live when CineFilm's
phase 6 does. CineFilm's sending is fire-and-forget, so a lost webhook is a missed light change, never a playback
fault.

**Required of CineFilm phase 6.** CineFilm is the owner's own app, so these are requirements for its plan, which the
owner can carry into `docs/engineering/foundation-plan.md` phase 6 as written:
1. `media.scrobble` is sent on **every** playback that reaches the credits marker (or 92 % without one), a rewatch
   included. Plex scrobbles only an unwatched item; CineFilm must not copy that, or a rewatched film's lights never
   come back.
2. Every payload carries, in Plex's places, `Metadata.ratingKey` (a stable id per film), `Metadata.viewOffset` (the
   position in ms) and `Metadata.duration` (the length in ms).
3. The skip flag is named and placed: **proposed** a top-level boolean `"skipLights": true` in the `payload` JSON,
   beside `event`, on every event of a playback started with "Dim the lights" off, and absent otherwise.
4. Optional: a remaining-runtime field, which CineLight would send as `transitionMs`. Not needed (below).
5. Webhooks for one playback are sent **one at a time, in event order**, each awaiting the answer (or its timeout) before
   the next is sent. CineLight answers at once and applies events in arrival order on one worker, so order on the wire
   is the order applied; two in flight at once could apply a pause and a resume the wrong way round (CineLight review,
   2026-12-15).
6. Missed events are not replayed later out of order. A lost `media.stop` is tolerated: CineLight starts a new session
   when the same film is played again after its credits fade has ended.

**Until CineFilm commits to these**, 9h's tests cover only the fields Plex itself sends (`event`, `ratingKey`,
`viewOffset`, `duration`), and the skip-flag test is **deferred**: it is written, against the committed name, in the
PR that adds the flag to CineLight's DTO.

- **Delete:**
  - `HueBridgeClient` use, `HueSceneCatalog`, `HueSceneCatalogController` and the bridge settings;
  - `HueResourceController` (`/api/hue/resources`): the settings screen reads the services' catalogue through
    `HomeControlHue` instead;
  - `HueStatusController`'s test-connection and `getHubId`: the status comes from `bridge/home` in `GET /v1/state`.
- **Keep** the gates in `PlexCommand.run` (78-90): the Hue switch, the unknown media type, and the per-media-type
  flags in `PlexCommandConfig`. Every new call below (snapshot, restore, recall) passes them first, exactly as the
  recall does today.
- **Respect CineFilm's skip flag.** A playback whose payload carries the skip flag ("Dim the lights" off) gets no
  snapshot, no start-scene dim, no restore and no stop scene, for every event of that playback. The flag is checked
  with the gates above, before any call. Its name is the one CineFilm commits to (proposed `skipLights`, above);
  CineLight's DTO gains it then, and an absent flag means "dim".
- **Add** `HomeControlHue`: as liminal's, with `X-Client-Id: cinelight`.
- **DTO:** `PlexMetadataDto` gains `ratingKey` (String) and `viewOffset` (Long, ms), both in Plex's format, which
  CineFilm's payload follows. `ratingKey` identifies the item.
- **Scenes:**
  - start and stop scenes become scene keys (`<group>_<scene>`), picked from `GET /v1/catalogue`, which already
    gives each scene's group and `level`;
  - the room is a group key;
  - `HueStatusController` reads `bridge/home` from `GET /v1/state`.
- **One playback session.** CineLight remembers two `ratingKey`s, the last snapshotted and the last restored, and
  they belong to **one playback session**: a session starts with a `media.play` and ends with `media.stop`. Both are
  cleared after `media.stop`, and on a `media.play` of a different `ratingKey` (a new session, such as an autoplayed
  episode). So a film rewatched the next day, or after a stop, is snapshotted and restored again, while a repeated
  `media.play` of the same item within a session is not.
- **Events:**
  - **First `media.play` of an item in a session:** take a snapshot only if three things hold: the group's
    `activeScene` is not the start scene; CineLight's own previous restore isn't still fading (CineLight remembers
    its end time); and the session has not already snapshotted this `ratingKey`. Then recall the start scene with
    `transitionMs: 10000` and `Prefer: wait=10`.
  - **`media.resume`:** recall the start scene only.
  - **`media.pause`:** recall the stop scene, as today (OD6).
  - **After the credits restore** (the session has restored this `ratingKey`; owner, 2026-12-15, OD6b):
    `media.pause` still recalls the stop scene, as OD6 says, so a pause during the credits brings the room straight up
    to the stop scene and cancels the fade-back. `media.resume` does **nothing**: the film is ending, so the room is
    not dimmed again. The later `media.stop` does nothing either (below), and the room is left at the stop scene or
    at the end of the fade-back, never dim. This replaces C8's first answer, where a pause after the restore did
    nothing. Tests: scrobble, pause recalls the stop scene; scrobble, pause, resume, stop recalls nothing after the
    pause and leaves the stop scene; scrobble, stop leaves the restore running; a pause before the scrobble recalls
    the stop scene and a resume then recalls the start scene.
  - **`media.scrobble`** is the credits moment: CineFilm sends it at the credits marker (or at 92 % when a film has
    no marker). CineLight restores with `{positionMs: viewOffset, durationMs: duration}` from the payload, so the
    room fades back over what is left of the film, the credits (PLAN 6.6). On `no-snapshot` it recalls the stop
    scene. The session remembers the `ratingKey` it restored.
  - **`media.stop`:** recall the stop scene as today, unless the session has already restored this `ratingKey`, when
    it does nothing, so stopping during the credits doesn't cut the fade. Either way the session ends.
  - **Optional CineFilm change:** since we own the sender, CineFilm may add a field such as the remaining runtime to
    the payload (requirement 4), which CineLight would then send as `transitionMs`. It is not needed: the default
    works on `viewOffset` and `duration`, which Plex's format already carries.
- **Ramps:** CineLight sends none in v1. Its recall or restore cancels any liminal ramp in the same room
  (`overridden`), which is the intent.
- **D29** (OD2): one snapshot per group, documented.
- **Tests:**
  - the event handling against the recorded Plex-format payloads above, using only Plex's own fields until CineFilm
    commits (the skip-flag test deferred, above);
  - the session: a rewatch after `media.stop` snapshots and restores again; a repeated `media.play` of the same item
    doesn't snapshot twice; a `media.play` of another item clears both keys;
  - Pact consumer tests write `pacts/external/cinelight-hue-service.json` (recall, snapshot, restore, catalogue,
    state). It is the first external file here (section 3).

## 5. Testing

Every new class follows PLAN §8 and AGENTS rule 7:
- no sleeps, and no `any()` or `lenient()`;
- waits use `TestPatience`;
- **every** schedule, runner and pacer test runs on `ManualScheduler` and a manual ticker, whose values are domain
  values and stay literal. No test uses a real scheduler.

- **Curves** (`platform-core` `ramp`, and each service's `Scale`):
  - **liminal is a reference, not the specification** (owner, 2026-12-15: "no one has ever used it"). The
    specification is this plan's formulas, checked by the formula and mirror tests and finally by the owner's eyes and
    ears in the hardware checks (9f). The golden fixtures are a regression reference: they show where and why the
    service differs from liminal. A difference is recorded with its cause, and the service keeps the correct
    behaviour; no liminal quirk is reproduced just to match.
  - **Golden fixtures, not a port.** A throwaway test in liminal, at the pinned commit 61805b5, calls its own
    `DuskLightFadeStepCalculator`, `DuskLightFadeCalculator`, `FadeCurve`, `SleepService.buildRampSchedule` and
    `AlarmJob.volumeAtStep`, and writes their output as JSON. Only the JSON is committed here, under each service's
    `src/test/resources/golden/liminal/`, with the commit hash in the fixture's header and a README beside it. The
    generator (short, as a `.java.txt` text file, never built) is kept beside the fixtures so a reviewer can read it,
    and nothing is committed in liminal. No port of liminal's curve logic lives here, and a "fix" can't creep into
    one. *As built in 9a:* liminal's `DuskLightFadeStepCalculator`, `DuskLightFadeCalculator` and `FadeCurve` are
    compiled from its source at the pinned commit and called. `SleepService` and `AlarmJob` could not be built
    stand-alone, so the generator holds verbatim copies of `buildRampSchedule`, `volumeAtStep` and `rampVolume`'s step
    count and interval, each marked with its line numbers and checked against the commit by script.
  - **Golden cases**, in the service that owns the scale:
    - hue-service: `cubic` and `linear` for starts 254, 152, 100 and 1, over 35 min, compared on units, offsets and
      mirek;
    - sonos-service: `logarithmic` from 40, 60 and 100 over 25 min, with the past-`p = 1` difference asserted as the
      documented exception (PLAN step 9); `linear` from 40 and 41; rising `wake` 10→60 over 30 min and 0→5 over
      2 min.
  - **Stated tolerances:**
    - Sonos sleep offsets: liminal rounds each gap and sums them, while the service rounds each offset, so the n-th
      offset may drift by up to about n/2 ms. The test allows `ceil(n/2)` ms at point n, and no more.
    - Hue: liminal's start brightness is an integer on 1–254; the service's `from` is that start as a percentage
      rounded to two decimals, so the service's start in units differs slightly, and the levels' offsets shift. The
      levels themselves are the same in every case. Over 35 min, computed from the formulas:

      | liminal start | service `from` | units | `cubic` offsets | `linear` offsets | mirek |
      |---|---|---|---|---|---|
      | 254 | 100.00 | 254.0000 | exact | exact | exact |
      | 152 | 59.84 | 151.9936 | within 30 ms | within 88 ms | within 1 |
      | 100 | 39.37 | 99.9998 | within 2 ms | within 4 ms | within 1 |
      | 1 | 0.39 | 0.9906 | no levels; the off point exact at `durationMs` | as `cubic` | none |

      The test asserts these bounds per case and no looser ones. A bound that a real run exceeds is a defect, not a
      reason to widen it.
    - Everything else is exact. **The 9a comparison found one more expected difference: `linear` from 41 over 25 min.**
      liminal divides the time into 21 gaps by integer division (71,428 ms, so its last step is 12 ms before the
      deadline), where the service rounds each offset and lands on `durationMs`. The levels are identical, and the
      difference grows to 12 ms at the last step (11 ms is the `ceil(n/2)` bound). The service is right (it lands on
      the deadline), so this is an expected, documented difference, with no owner confirmation needed, and the test
      pins it to its cause. No other difference was found: Hue matches the table exactly, `logarithmic` from 40 is
      within 3 ms, from 60 and 100 differ only by the documented tail, and both `wake` cases are exact.
  - **The 500 ms floor** is tested per device (2.2): on Sonos, no gap under 500 ms and later points pushed; on Hue,
    no transition under 500 ms and offsets unmoved.
  - **No golden reference** for falling `wake` (O22 added it; liminal only rises) or rising `linear` (O21). Both are
    tested against their formulas only.
  - **Formula:** for every curve, both directions and both scales:
    - offsets are monotonic;
    - the floor holds as above;
    - the first point turns on from off;
    - the last point lands exactly on `to` at `durationMs`;
    - `wake` with `durationMs` under a minute is one step, and with fewer minutes than levels takes `minutes` steps.
  - **Mirror** (`cubic`, `logarithmic`, Hue `linear`): a rising offset equals `durationMs` minus the falling offset,
    within 1 ms.
  - Plus: colour-only ramps; fractional `from`; `unitsAt` interpolation; `rebase`; `from(offset)` resume, where a
    cubic fade from 100 % resumed halfway continues at 12.5 %.
- **Runner** (`platform-core` `command`, with a recording executor):
  - points at their ticks; a late wake doesn't drift;
  - the runner never waits on a queue lock: with a queue lock held by a gated hook, a wake returns, the ramp stays
    due, and the point is enqueued at the next wake;
  - at most one queued point per resource;
  - points absent from the outcome store, the event log and `pendingCommandId`;
  - `Ongoing` frees the worker; the ramp is `running` in `status(id)`; `sequenceOf` returns its acceptance sequence;
  - **install at the boundary** (M1), each through a gated executor:
    - the executor throws: the command is `failed`, nothing is installed, no point is ever enqueued;
    - shutdown begins while the executor runs: the command is `abandoned`, nothing is installed, the `ramp` member
      stays null (S6);
    - the stuck-lock fallback takes the queue while the executor runs: the existing `running != finished ||
      view.abandoned()` guard installs nothing;
  - `QueueView` carries an immutable `RampView`: a lock-free reader never sees `running` cleared without the ramp
    installed, and a `RampView` read before a rebase keeps its old plan and bases after it (R5);
    `settleAll` on a stuck queue settles the ramp `abandoned`, clears the member, and discards points silently;
  - **point liveness:** a point held in a gated executor past `max-run` + 30 s fails the queue's `running` check;
    abandoning that queue records no outcome and emits no event for the point;
  - **dropping ended ramps:** after a cancel, `forget` removes the ramp, and a wake with `forget` suppressed drops it
    because its slot no longer holds the id;
  - **the starter without a pacer:** no `RampRunner` bean, and `ServiceLifecycle.stop()` runs as before;
  - a device report during a ramp keeps the `ramp` member (`tracker.state` carries it);
  - each `CancelReason` path settles exactly once (the `Settlement` marker), with `byCommandId`;
  - cancel and point race through a gated executor: the point either ran before the cancel or never runs;
  - replace: a queued second ramp leaves the first running until it is installed (`RampSpec.onRamp` is `NONE`);
  - `ENDING`: an `on: false` or a pause report after the `END` point is taken doesn't cancel;
  - idempotent `rampKey`;
  - `Prefer: wait` returns at install, woken by `finish()`'s `outcomes.wake()`, with no polling; **R21:** in the
    until-started mode a ramp whose executor is held (status `running`, no `RampView`) does not answer, and answers
    once installed; in the until-final mode `GET /v1/commands/{id}` on an installed ramp keeps waiting;
  - shutdown: the `stopped` flag set before any slot is cleared; ramps `abandoned`, points (`HOLD` included) dropped
    and members cleared before the drain; no point enqueued after; a queue whose lock is held by a gated hook is
    skipped by the bounded `tryLock` and its ramp settled by the stuck-lock path;
  - **R20:** `stop()`'s `tryLock` misses (a gated hook holds the lock), the hook is released, and `abort()` gets the
    lock: the ramp ends `abandoned`, its points are dropped and the `ramp` member is cleared; likewise for a holder
    that resumes into `settleWhatIsHeld`;
  - **R25:** with a point running and one queued, `pendingCommandId()`, `runningBefore`, `supersedeQueued`,
    `status` and `sequenceOf` each ignore them;
  - liveness check fails when the loop stalls;
  - `settleTimeout` per spec (9s);
  - `RampClock` converts `startAt` on a fixed clock and is never read again.
- **Hue:**
  - `HueRampPacer`: three concurrent ramps never exceed one call a second in total; each ends on `to` at its `endAt`;
    a user command waits at most one slot; a ramp yields while the limiter isn't `quiet`;
  - **one ramp's queue blocked** behind a gated user command: the other ramps keep their calls, the blocked ramp
    holds no budget, and its point, once it reaches `acquire` while another ramp call holds the budget, is skipped;
  - the measured interval: with a user command taking slots, the next transition lengthens to match;
  - chords above `MAX_TRANSITION_MS`;
  - the resampled body's target and transition, and the 500 ms transition floor;
  - `on: true` on the first call, from omitted `from` (at 0) and from an explicit `from` (at `from`); **R2:** the
    first call fails, then the second is skipped by the budget, and the third still carries `on: true`; after one
    lands, none does;
  - **R1:** a ramp that starts with the group off is not cancelled by the `on: false` reports before its first call
    lands, nor by a report of the old level just after it (the value before the ramp is in the band); **R22:** a
    stale `on: false` arriving after the first call landed but before any `on: true` report doesn't cancel, and an
    `on: false` after an `on: true` report does;
  - the off call at the end;
  - the detached `HOLD` on `DELETE`: it runs after the ramp is cancelled, with the target fixed at the `DELETE`; a
    lighting command queued after it drops it; shutdown drops it;
  - all-off and overlap cancellation, including an overlap at install (cancel after the own lock is released), and
    **two overlapping ramps installed at once** through gated executors: only the older is cancelled;
  - `BridgeLimiter.quiet()` answers while another thread holds the limiter's lock (gated), without blocking;
  - `HueRampWatch` inside and outside the band, on `on: false` and on a scene, and silent in `ENDING`;
  - offline skip and catch-up;
  - the end retried until `endAt + 60 s`;
  - D23 `mirek` projection, xy lights left out, `mirek` ignored by settle matching, and `mirekFrom` defaulting and
    `no-mirek` (9s and 9c);
  - against `FakeBridge` over TLS: one ramp end to end.
- **Sonos:**
  - `VolumeRampRunner` takes T, V and W in order (`HouseholdLocks` throws on a breach);
  - `newerApplied` with the member's base: a newer `set-volume` cancels and skips;
  - **own-room rebase:** a point queued behind a nudge on the ramp's room runs after `finish()` has rebased from
    `Succeeded.applied`; it writes on the rebased curve and the room's base equals the nudge's sequence, so the
    nudge is not read as newer. (A point can't run between the nudge's write and its result there: one worker.)
  - **member rebase** (M2), through a gated executor that holds the member's nudge after its write and before its
    follow-up, while a point runs on the ramp's room: the point skips that member and doesn't cancel; after the
    follow-up, the next point writes and records the member's base equal to the nudge's sequence;
  - **R3:** a `set-volume` accepted on member B after the ramp, then a nudge on member A: A's base is raised, B's is
    not, so the next point sees B's write as newer and cancels `overridden`, instead of writing over it;
  - **R23:** the follow-up finds the ramp by nudge id in the published views with no ramp-queue lock held, and the
    rebased plan starts at the nudge's `Succeeded.applied` volume;
  - **R4:** a member nudge whose runner throws after `markRebase` clears its mark through the settle path; a failed
    and a dropped nudge clear theirs; two nudges on one member keep separate marks; a mark whose follow-up is
    suppressed expires after `max-run` + 30 s on the manual ticker;
  - members re-read per point; fixed-volume skipped;
  - a cap clamps;
  - pause and stop end it, on the room and on a member (member cancel after the member's lock is released); so
    does a drop (`PLAYING` to `STOPPED` with every other field kept); a change of transport URI while `PLAYING`
    ends it, with `source` unchanged (radio to radio);
  - the pause watch acts on a change only: a ramp installed while its stream reports `TRANSITIONING` then `STOPPED`
    then `PLAYING` is not cancelled; `PLAYING` to `PAUSED` cancels;
  - a member's outside volume change rebases, after the member's lock is released; a value inside the band of the
    last two sent is ignored;
  - `thenOff` pause with the 800 retry, and silent in `ENDING`;
  - **the two END scopes** (S7): a member `set-volume` before the commit cancels and the pause is skipped; a nudge
    there doesn't rebase and the pause runs; a cancel after the commit (`PAUSING`) is ignored and the ramp ends
    `succeeded` when the pause lands; **R24:** `DELETE` after the commit answers 409 `ramp-ending`;
  - two ramps on overlapping groups: the older is `replaced`;
  - a regroup mid-ramp, gated on a held device call;
  - lock-wait skips a point, not the ramp.
- **Web:**
  - MockMvc for each endpoint and every 400 rule (each field, past `startAt` without `from`, `mirekFrom` alone, no
    change, bounds);
  - an empty body is 400;
  - `DELETE` 200 and 404 `no-ramp`, and 200 while the device is offline and while the queue is full;
  - `Prefer: wait` at install: 202 `running` with `Preference-Applied`;
  - a defaulted `from` equal to `to` at run time: `succeeded` with `noop`; a given `from` equal to `to`: 400;
  - the OpenAPI drift test;
  - `ApiDocumentationTest`;
  - each `EnvelopeSchemaTest` with `ramp` and with `ramp: null`.
- **Architecture:**
  - the new `ramp` layer in platform-core's `layeredArchitecture`, depending only on `java..`;
  - **R26:** the starter's rule (only its auto-configuration constructs `RampRunner`) and `ServiceRules` (no service
    class constructs it; only `config` declares a pacer or watch bean or depends on it);
  - `RampClock` in the wall-clock owners;
  - each rule with its bite test.
- **Pact:** section 3.
- **PIT:**
  - platform-core (`ramp`, `command`), hue-service `command` and `catalogue`, and sonos-service's "rest" shard;
  - at 85 %, killing every survivor that points at untested behaviour.

  The curve math invites equivalent mutants on rounding. Each one kept is named in the PR, never suppressed.
- **Stability loops** (CLAUDE.md): the runner, pacer and Sonos ramp tests, 4 × 5 in one JVM, then one full gated
  `verify`, then PIT last on the final tree.

## 6. PRs and build order

Each code PR is built by a Sonnet builder in a worktree with the usual gates and a `changelog.d/` entry. Opus
reviews the diff; Codex reviews; zero Sonar issues are required. 9b1, 9b2, 9c and 9d are foundational or concurrency
PRs, so each gets two independent review lenses before it opens.

1. **9.0, docs:** this plan with the owner's answers; PLAN §10 step 9 and §6.1, §3.2 and §3.4 aligned (including
   `device-offline`, `resource-gone`, `cancelReason`, the floor per device, and the D13 refinement); ADR-0021, 0027
   and 0004 amendments; the new ADR; the H5-REVIEW notes under D13 and D23; AGENTS. Written by the planning session.
   Each of these is recorded in its document as a **deliberate, dated change**, with its reason:
   - PLAN step 9's "a ramp that changes nothing is 400" is kept, and gains the run-time `noop` case (2.1);
   - PLAN §11 question 9's CineLight paragraph (Plex, timing from the credits marker, re-armed on pause, resume and
     seek) is replaced: CineFilm sends the webhooks, and the restore runs on `media.scrobble` at the credits marker
     (OD9, section 4);
   - PLAN step 9's cancellation rule and ADR-0021's Decision: a Sonos outside volume change rebases (OD1).
2. **9s, settle and mirek** (early, standalone, independent of the runner):
   - `CommandSpec.settleTimeout()` and its use in `DesiredTracker`;
   - `settleTimeout` on Hue's transition specs;
   - D23 `mirek` in `GroupState`, `Lighting` and `StateProjector`, excluded from settle matching;
   - API.md.
3. **9a, curves:** `platform-core` `ramp` (device-free math), `HueScales` and `SonosScales`, the golden fixtures and
   the golden, formula and mirror tests. Nothing wired. **The golden diff is run here**, against the stated
   tolerances. Any difference that isn't the documented logarithmic tail goes to the owner before 9c and 9d.
4. **9b1, the shape:** `Outcome.Cancelled`, `CANCELLED`, `CancelReason`, `cancelReason` and `byCommandId`;
   `ResourceState.ramp` (required, nullable) and `RampState`; the schema, `EventCodec`, `StateController`,
   `PlatformOpenApi`; `EnvelopeSchemaTest`s; and deck-adapter's and admin-app's tolerance and pact additions (formerly
   9e), except admin-app's `cancelled` pact, which moves to 9c and 9d. No ramp can be created yet.
5. **9h-pact, CineLight's contract:** CineLight's consumer pact (existing endpoints only) committed to
   `pacts/external/`, with `HueExternalPactTest`. It creates the folder. CineLight's own move (9h) can follow at
   once in its repository: it needs no ramp. 9h is tested against recorded Plex-format payloads and can merge before
   CineFilm sends anything; the lights follow films once CineFilm's phase 6 ships (section 4).
6. **Hardware probes (owner task, before 9c and 9d).** They are curl probes, scripted like FIRST-DEPLOY §7 item 6,
   which already covers the first:
   1. PLAN §6.1's `MAX_TRANSITION_MS` (FIRST-DEPLOY §7 item 6, if not yet recorded);
   2. a mid-transition read: does the group report the target or the current value;
   3. whether `grouped_light` takes `color_temperature.mirek`;
   4. step 4 check 6: drop versus pause versus source switch, which fixes `SonosRampWatch`'s drop states.

   **Results (2026-12-16, recorded in PLAN 5.6 and 6.1):** (1) the maximum is 6,000,000 ms, so `MAX_TRANSITION_MS`
   drops from the provisional 6,553,500 in 9c (`Validation.java`, the OpenAPI document, API.md); (2) a read during a
   transition returns the target at once, so a point counts as reached when sent, the watch band's answer is "the
   target", and no settle timeout has to cover a transition; (3) one `grouped_light` call sets mirek; (4) a drop and
   a user stop are identical apart from timing, so any stop cancels a Sonos ramp (2.4, owner), and a source switch
   shows in the transport URI, not `source`.

   The planning session adds probes 2 to 4 to FIRST-DEPLOY in 9.0. Results go into PLAN in public-safe terms. A
   result that contradicts the plan becomes a plan change before 9c or 9d is briefed.
7. **9b2, the runner:** `Outcome.Ongoing(RampStart)`; `ActiveRamp`, `RampView` and `QueueView`'s new members;
   `RampPoint`, `RampRunner`, `RampPacer`, `RampWatch`, `RampClock`, `RampCommands`; the lane, its liveness, and the
   install in `finish()` (`RampLane`); `onRamp`; the `CommandLedger` methods; the starter's `CommandResponses`,
   `PreferWait` and `ServiceLifecycle`; wall-clock and ArchUnit updates. **It merges alone:** the starter builds
   `RampRunner` only when a `RampPacer` bean exists (2.3), and no service supplies one until 9c or 9d, so both
   services run unchanged. Its tests drive the runner with a test pacer in platform-core. **`endAt` is 9b2's
   guarantee** (decided in the 9b1 review): `RampState` does not check that `endAt` is not before `startAt`, because
   ordering two `Instant`s is barred outside the wall-clock owners. The ramp layer's `RampView` builder must derive
   `endAt` from `startAt` plus the duration, and a test there must assert that `endAt` is never before `startAt`.
8. **liminal's consumer pacts**, in liminal, for ramp, `DELETE`, the state message with `ramp` and the `cancelled`
   command message. Written before 9c and 9d, so those PRs verify them.
9. **9c, Hue** (after 9b2 and the probes):
   - `BridgeLimiter.quiet()`, and `putGroupedLight` with a `Supplier`;
   - `RampSpec`, `HueScales` wired, `HueRampStarter`, `HueRampPoints`, `HueRampPacer`, `HueRampWatch`;
   - all-off and overlap cancellation;
   - `Validation.ramp`;
   - the controller, `openapi.json`, API.md;
   - `HueRampPacer` as a bean, which turns ramps on in hue-service;
   - liminal's Hue pact file committed and verified: `HueExternalPactTest` gains a message target and
     `@PactVerifyProvider` producers built from real `RampState` and `Outcome` types; the stub executor answers
     `Outcome.Ongoing` for `ramp` (or the real runner runs), so `Prefer: wait` gives 202 `running`; ramps one
     interaction installs are cancelled after it, so the shared context stays quiet;
   - admin-app's `cancelled` outcome pact against hue-service.
10. **9d, Sonos** (after 9b2 and the probes, in parallel with 9c):
    - `RampSpec`, `SonosRampStarter`, `VolumeRampRunner`, `SonosRamps` (covering lookup), `SonosRampWatch`;
    - `onRamp` on `VolumeStepSpec` and `TransportSpec`; `markRebase` in `VolumeRunner` and the follow-up in the
      member's settle path;
    - the cancels in `VolumeRunner`, `GroupVolumeRunner`, `TransportRunner` and the play volume step;
    - `Validation.ramp`;
    - the controller, `openapi.json`, API.md;
    - the Sonos pacer as a bean, which turns ramps on in sonos-service;
    - liminal's Sonos pact file and `SonosExternalPactTest`, with the same message target, `Ongoing` stub and
      clean-up as 9c's;
    - admin-app's `cancelled` outcome pact against sonos-service.
11. **Release, then 9f, hardware checks with the owner:**
    1. the curves against liminal on the real devices;
    2. the wake glide;
    3. three bedrooms ramping together, smooth enough at about 3 s steps;
    4. the `HueRampWatch` band against the bridge's merged events, and the Sonos band;
    5. `thenOff` pause;
    6. a restart mid-ramp and a re-post.

    Results go into PLAN in public-safe terms. A result that contradicts the plan becomes a PLAN change and a fix.
12. **9g, liminal**, in its repository, after the release that carries 9c and 9d.
13. Then step 7 and 7a, as PLAN §10 orders.

## 7. Risks

- **The queue core changes.** The point lane, `Ongoing`, a ramp slot in `QueueView` and an install in `finish()`
  touch the most-reviewed code in the platform. Mitigation:
  - the lane is a separate class;
  - every new path settles through the existing `Settlement` marker;
  - the install shares `finish()`'s critical section, so there is no second scope to race;
  - two review lenses each for 9b1 and 9b2;
  - deterministic race tests through gated executors, all on `ManualScheduler`.
- **Hardware unknowns** shape the Hue design:
  - `MAX_TRANSITION_MS`, the mid-transition read and mirek on a group were probed on 2026-12-16 (section 6);
  - how decimal brightness is rounded.

  The probes run before 9c and 9d, so a wrong guess is a plan change, not a fix after release. What remains (the
  band against merged events, smoothness) is checked in 9f, and shows as false `external-change` cancellations or a
  visible step.
- **Pause versus drop on Sonos:** settled by probe 4. They can't be told apart, so any stop cancels (owner,
  2026-12-16). A sleep ramp whose stream drops ends; the lights still fade to off.
- **The Hue budget.** With N ramps each room steps about every N seconds, longer while user commands take slots. A
  cubic head with eight ramps may visibly step. ADR-0021 accepts this; 9f measures it.
- **Restart leaves devices mid-fade.** If the service restarts and liminal is down too, the lights stay part-way
  and the music keeps playing. This is accepted by O10; `docs/API.md` must say it plainly.
- **Wall clock.** `startAt` brings a client's clock into the schedule. A client whose clock is skewed by more than
  `max-lead` gets 400. A wall step after acceptance changes nothing, because the ticker owns the schedule from then
  on.
- **Golden fidelity.** The fixtures come from liminal's own code at a pinned commit, so they can't drift from it. They
  are a regression reference, not the specification (owner, 2026-12-15).
  The risk moves to the generator, which is short, kept beside the fixtures as text, and reviewed in 9a.
- **External consumers.** Without a broker, the `pacts/external/` files can go stale against liminal and CineLight.
  Both are mothballed, so the risk is small, and it is named. A missing file fails its provider test (no
  `@IgnoreNoPactsToVerify`).
- **Shutdown budget.** Stopping ramps adds a step before the 8 s drain inside the 20 s grace. It makes no device
  call, so it should take milliseconds. A test bounds it.
- **CineLight depends on CineFilm.** CineFilm's phase 6 sends no webhook yet, and it is CineFilm's last phase. 9h is
  tested against recorded Plex-format payloads, so it can merge first, but the lights follow films only once phase 6
  ships. If CineFilm's payload drifts from Plex's format (a field renamed, the skip flag's name), the recorded
  fixtures won't catch it; phase 6 should be checked against CineLight's fixtures when it lands.

## 8. Questions for the owner

None is open. The owner answered every question on 2026-12-15 (the "Owner decisions" at the top). What remains is
hardware, settled by the probes before 9c and 9d (section 6, item 6) and the checks in 9f.

**Dropped, already decided:**
- Q1 (curves on offer): O5 and O21/O22, PLAN §11 question 10: named curves only, the four.
- Q5 (volume ramps and each room's maximum): O8, and PLAN 5.1's `set-volume` clamp: each room capped at its own
  maximum, `to` above it clamped.
- Q8 (what counts as a pause): probe 4 showed a drop and a user stop look the same, so any stop, pause or source
  switch ends the ramp (owner, 2026-12-16; this replaces O4's "a drop doesn't").
- Q13a (restore cancels a ramp): PLAN step 9's cancellation rule (any command of the ramp's family) and PLAN 6.6
  (restore is in `lighting`).
- Q13c (restore stays one long transition): PLAN 6.6, "ends early rather than being split (unlike step 9's ramps)".
- Q16 (the logarithmic tail): PLAN step 9, "nothing is ever scheduled after it". The golden test names the
  difference.

**Settled as plan defaults, accepted by the owner 2026-12-15** (OD10; stated where they apply): Q2 maximum and
minimum duration (2.1), Q3 concurrent ramps (2.9), Q4 `startAt` window (2.1), Q6 a nudge on any member rebases
(2.4), Q9 `Prefer: wait` until started (2.9), Q10 synchronous `DELETE` with a Hue hold (2.9), Q11 offline mid-ramp
(2.8), Q12 `abandoned` at shutdown (2.3), Q13b a snapshot during a ramp captures mid-fade (2.3), Q17 no readable
mirek fails at start (2.1), Q18 same key, different body replaces (2.9), Q19 `ramp` removed at the end (2.7), Q20
`pacts/external/` (3), Q23 the Hue settle window (2.6), Q25 the Hue watch band (2.6), Q26 the group at each point
(2.5), Q27 overlapping Sonos groups: the newer replaces (2.4).

**Answered by the owner 2026-12-15**, each with the recommendation the plan made:
- Q7 outside change: Hue cancels, Sonos rebases (OD1). Today's PLAN wording said cancel for both.
- Q13d snapshot ownership: one per group (OD2). The alternatives were keying by `X-Client-Id` or a named
  `snapshotKey`; either is additive later.
- Q14 dusk start: the current brightness (OD3). Today, with the lights off, both options did nothing (liminal sends
  no `on`); with the services, the chosen option still does nothing, while a derived `from` would have turned the
  lights on.
- Q15 the extra 10 minutes: kept, ending off (OD4). Today they were never seen, because `cancelFade` truncated the
  fade when the music ended; now the lights keep fading 10 minutes after the music, then go off.
- Q21 Spotify: dropped (OD5).
- Q22 CineLight on pause: the stop scene (OD6).
- Q24 wake lights: brightness % equal to volume % (OD7).
- Q28 a Plex secret for markers: withdrawn by OD9 (CineFilm sends the scrobble at the credits marker).
- Q29 music already playing at sleep: kept (OD8).

## Review log

v1 was reviewed through two lenses on 2026-12-14. Every finding is folded in; nits are fixed here too, since this is
a doc. The owner's answers and the CineFilm correction of 2026-12-15 follow the two lenses.

**Lens 1: core design and concurrency**

| Id | Finding | Resolution |
|---|---|---|
| M1 | `startRamp` from the executor left a window where a ramp had touched a device but wasn't installed, and a second lock scope to race. | `Outcome.Ongoing(RampStart)`; `finish()` installs in the same critical section that clears `running` and never settles it; `startRamp` removed; the executor makes no device call; the first point is the first device call. Tests for a throw, a watchdog expiry and a shutdown at the boundary (2.3, 5). |
| M2 | A point running between a nudge's write and its rebase saw a newer write and cancelled the ramp `overridden`. | `ActiveRamp.baseSequence`; a rebase marked pending at enqueue under the queue lock, or by `VolumeRunner` through `ledger.markRebase` before W for a member; a point skips such a member; `rebaseRamp` raises `baseSequence`; gated tests for the own room and a member (2.4, 2.5, 5). |
| M3 | Putting `Scale.HUE_BRIGHTNESS` and `SONOS_VOLUME` in platform-core contradicts D13 ("curves stay in the services") and PLAN §2. | platform-core holds only device-free math; each service defines its `Scale`. Recorded as an explicit refinement of D13 in the ADR-0021 amendment and an H5-REVIEW note, not claimed as D13 (2.2, 3, 6). |
| M4 | The slot wasn't in `QueueView`, so readers and the shutdown fallback could see an inconsistent pair, and reports could erase the `ramp` member. | `QueueView(running, queued, ramp)` published atomically; `settleAll` abandons the ramp; `ramp` computed only in `publish()`; `tracker.state(...)` carries it (2.3, 2.7, 5). |
| S1 | The runner could block the shared scheduler thread on a queue lock. | Re-arms with `scheduler.schedule(...)`; `tryEnqueuePoint` uses tryLock, a miss retried at the next wake; every test on `ManualScheduler` (2.3, 5). |
| S2 | The ramp's own end (Sonos `thenOff` pause, Hue off) could trip its own watch; Sonos had no band. | `ENDING` phase set when the `END` point is taken silences those; Sonos uses a band of the last two values sent, as Hue does (2.3, 2.4, 2.6). |
| S3 | The default `onRamp` would cancel the old ramp `overridden` when a new ramp was merely queued. | `RampSpec.onRamp` returns `NONE`; the old ramp is `replaced` at install. Snapshot has no family, so it gets `NONE`, consistent with Q13b (2.3). |
| S4 | The `DELETE` `HOLD` point would be discarded because its ramp was already cancelled. | `HOLD` is detached, with its target fixed at the `DELETE`; tested (2.3, 2.9, 5). |
| S5 | Counting a point as in flight from enqueue let one blocked queue stall every Hue ramp. | In flight only from `acquire`; a point reaching `acquire` while another holds the budget is skipped; tested with one queue blocked (2.6, 5). |
| S6 | An install after `RampRunner.stop()` left a ramp no one would end. | `finish()` settles it `abandoned`; `stop()` clears every `ramp` member; tested (2.3, 5). |
| S7 | The Sonos `END`'s two lock scopes left a nudge or cancel between them undefined. | Defined: a cancel skips the pause; a nudge doesn't rebase in `ENDING` and the pause runs; tested (2.5, 5). |
| S8 | A member's outside change or pause would take the ramp's queue lock while holding the member's. | Deferred: `ledger.cancelRamp` or `RampLink.rebaseRamp` after the member's lock is released (2.4, 2.5). |
| N1 | `ramp` should be required and nullable, like `desired`. | Done (2.7, 3). |
| N2 | `byCommandId` against `intoCommandId`, and the outcome `reason` against the problem `reason`. | The outcome field is `cancelReason`; `byCommandId` is documented beside `intoCommandId` (2.3, 3). |
| N3 | Slot gaps undocumented. | The next call is aimed from the measured interval, and API.md states the step size (2.6). |

**Lens 2: clients, API, tests and delivery**

| Id | Finding | Resolution |
|---|---|---|
| 1 | The CineLight credits design assumed a Plex token, `ratingKey`, `viewOffset` and a seek webhook, none of which exist. | Restore on `media.scrobble` with `{positionMs: viewOffset, durationMs}`; `ratingKey` and `viewOffset` added to the DTO; `ratingKey` identifies the item; markers were then an optional follow-up (question 28), withdrawn on 2026-12-15 when CineFilm became the source and sends the scrobble at the credits marker (OD9) (4). |
| 2 | `wake` divided by zero under a minute, and Hue wake didn't land on the volume's levels. | `minutes = floor(durationMs/60000)`, `steps = max(1, min(range, minutes))`; Hue wake counts range in whole percent (2.2, 5). |
| 3 | liminal's snooze and stop left Hue wake ramps running. | They `DELETE` with `rampKey` `wake-<alarmId>-<firing>` (4). |
| 4 | Sleep start would restart what was already playing. | Skip the stream post when `PLAYING`; added as question 29, answered by OD8 (4, 8). |
| 5 | liminal would lose its "struggling" push. | `ramp` carries `failures` and `lastProblem` (2.7, 4). |
| 6 | An explicit `from` while the group was off was undefined. | The first call sends `on: true` at `from` (2.6). |
| 7 | D23's `mirek` is approximate (xy lights drop out, lights clamp), so settling on it could hang `desired`. | Excluded from settle matching; documented (2.6). |
| 8 | Same as M3. | See M3. |
| 9 | `DELETE …/ramp` would be refused 503 or 429 exactly when it is needed. | It skips both intake checks; tested (2.9, 3, 5). |
| 10 | CineLight's delete list missed the gates and two controllers. | Keeps `PlexCommand.run`'s gates (78-90); deletes `HueResourceController` and `HueStatusController`'s test-connection and `getHubId` (4). |
| 11 | A verbatim port risks drift; tolerances and the floor were unstated. | JSON fixtures from a throwaway generator in liminal at 61805b5, only fixtures committed; tolerances stated; the 500 ms floor defined per device (2.2, 5). |
| 12 | External pacts: ordering, and `@IgnoreNoPactsToVerify` could hide a missing file. | liminal's pacts written before 9c/9d and verified there; no `@IgnoreNoPactsToVerify`; CineLight's pact lands first and creates `pacts/external/` (3, 6). |
| 13 | Build order. | 9s (settle, D23) early and standalone; 9e folded into 9b1; 9b split into 9b1 (shape) and 9b2 (runner); golden diff in 9a; hardware probes before 9c/9d as an owner task (6). |
| Q | Owner questions. | Q1, Q5, Q8, Q13a, Q13c, Q16 dropped with citations; Q2–Q4, Q6, Q9–Q12, Q17–Q20, Q23, Q25–Q27 made defaults in place; Q7, Q13d, Q14, Q15, Q21, Q22, Q24 kept with options and a recommendation; Q28 and Q29 added; Q14 and Q15 carry today's behaviour. All then answered on 2026-12-15 (below) (8). |
| N1 | `Prefer: wait`'s 202 with `Preference-Applied` contradicts API.md's table. | The table gains rows for a started ramp and for `cancelled` (2.9, 3). |
| N2 | An omitted Sonos `from` reads the addressed room, not the group. | Documented in 2.1 and API.md. |
| N3 | O22's falling `wake` has no basis in liminal's code. | No golden reference; formula tests only (5). |
| N4 | liminal forbids a zone and a room inside it. | Recorded in "Why" and kept in liminal's settings (4). |

**Owner, 2026-12-15**

| Id | Input | Resolution |
|---|---|---|
| OA | The owner accepted every recommendation and every plan default. | Recorded as OD1 to OD8 and OD10 in "Owner decisions"; every default marked "accepted by the owner 2026-12-15" in place; section 8 has no open question. OD1 changes PLAN's wording for a Sonos outside change (cancel becomes rebase), carried into PLAN in 9.0. |
| OC | Plex is being turned off; CineLight's webhooks come from CineFilm's phase 6, Plex-compatible, with the scrobble at the credits marker and a per-playback skip flag. | OD9. `POST /plex` stays the intake; restoring on `media.scrobble` is the credits moment, so question 28 and the markers follow-up are removed; extra payload fields (the remaining runtime) are an optional CineFilm change, with `viewOffset` and `duration` as the default; the skip flag suppresses snapshot, dim, restore and stop scene for that playback; 9h is tested against recorded Plex-format payloads and goes live with CineFilm's phase 6; every reference to Plex as the live source is fixed (Why, goals, non-goals, 4, 6, 7, 8). |

**Refuter, on v2 (2026-12-15)**

| Id | Finding | Resolution |
|---|---|---|
| R1 | Must-fix. The Hue watch cancelled a ramp that starts with the lights off, on their `on: false` reports before `ENDING`. | The watch is inactive until the first call lands (`watchArmed`), and `prevAim` starts as the value before the ramp, so the old level is inside the band (2.3, 2.6, 5). |
| R2 | Must-fix. "Only the first call sends `on: true`" left lights off when that call failed or was skipped. | `onPending`: every call carries `on: true` until one carrying it lands (2.6, 5). |
| R3 | Must-fix. One `baseSequence`, raised by a nudge, hid a `set-volume` accepted on another member in between, so the ramp wrote over it. | A base sequence per member, raised only for the nudged member; points use the applied ledger's sequence overloads (2.3, 2.4, 2.5, 5). |
| R4 | Must-fix. A pending-rebase mark could leak (a throwing nudge; clearing needed the ramp's lock). | Marks keyed by the nudge's command id; cleared through the ledger after the member's lock is released on every outcome, from the member's settle path; expiry at `max-run` + 30 s as a backstop (2.4, 5). |
| R5 | Must-fix. `QueueView` held the mutable `ActiveRamp`, so lock-free reads could be torn. | An immutable `RampView` is published in `QueueView`; the runner, pacers, `sequenceOf` and `status` read only it (2.3, 5). |
| R6 | M1's watchdog case: `max-run` is a liveness signal, not an interrupt. | The claim and its test are dropped; the stuck-lock case is covered by the existing `running != finished || view.abandoned()` guard (2.3, 5). |
| R7 | Who rebases the own room was unstated, and the gated own-room test was impossible (one worker). | `finish()` rebases from `Succeeded.applied`, with no mark; the test is replaced by one that holds: a point queued behind the nudge runs on the rebased curve (2.4, 5). |
| R8 | The point lane's liveness was undefined. | A running point is an internal `RunningCommand` in `QueueView.running`, so the `running` check trips on it; queued points are in `QueueView.points` and count for `headWaitingSince`; abandonment skips internal entries, so no event is emitted for points (2.3, 5). |
| R9 | `Prefer: wait` at install had no mechanism. | The wait's readiness check accepts an installed ramp, found in the published `RampView`; `finish()` already wakes the `OutcomeStore` after install (2.3, 2.9, 5). |
| R10 | `RampRunner.stop()`'s order, its locking, the runner dropping cancelled ramps, and the `HOLD` at shutdown were loose or inconsistent. | `stopped` flag first; bounded `tryLock` per queue, falling back to `queues.shutdown`'s stuck-lock path; `forget` plus a per-wake backstop drops ended ramps; shutdown drops every point, `HOLD` included, in 2.3 and 2.9 alike (2.3, 2.9, 5). |
| R11 | `BridgeLimiter.quiet()` would take the limiter's lock on the scheduler thread. | Lock-free: a volatile waiting count written under the limiter's lock (2.6, 5). |
| R12 | Two overlapping Hue ramps installed at once would cancel each other. | `cancelRamp(…, olderThan)`: only the older, by acceptance sequence, for Hue and Sonos overlaps (2.3, 2.4, 5). |
| R13 | The Sonos `END` after a cancel had no commit point. | `PAUSING` set under the queue lock between the scopes is the commit point; later cancels are ignored and the outcome is `succeeded` (2.5, 5). |
| R14 | The Sonos pause watch would cancel a ramp on its own stream's start states. | It cancels only on a change away from `PLAYING`, never on a state alone; the watch gets the previous report (2.3, 2.4, 5). |
| R15 | 9b2 couldn't merge alone, and admin-app's `cancelled` pact couldn't be produced in 9b1. | `RampRunner` is a conditional bean, built only with a `RampPacer`; services supply theirs in 9c and 9d. The admin-app pact moves to 9c and 9d, where a ramp can be posted and deleted (2.3, 3, 6). |
| R16 | The 9.0 PLAN and ADR amendments weren't recorded as deliberate changes. | Listed in 9.0: PLAN's 400 for a no-change ramp kept, with the run-time `noop` added; PLAN §11 question 9's CineLight paragraph replaced (CineFilm, scrobble at the marker); PLAN step 9 and ADR-0021's Decision amended for OD1 (2.1, 3, 6). |
| R17 | The golden tolerances for starts 152, 100 and 1 weren't numeric. | A table computed from the formulas: 254 exact; 152 within 30 ms (`cubic`), 88 ms (`linear`), 1 mirek; 100 within 2 ms, 4 ms, 1 mirek; 1 has no levels, off exact (5). |
| R18 | CineFilm: a rewatch may not scrobble, the payload fields and the skip flag's name were assumed. | A "Required of CineFilm phase 6" list: scrobble on every playback reaching the marker, `ratingKey`, `viewOffset` and `duration` carried, the flag named (proposed `skipLights`). Until CineFilm commits, 9h's tests use only Plex's own fields and the skip-flag test is deferred (4). |
| R19 | CineLight's remembered `ratingKey`s had no scope, so a rewatch would never snapshot or restore. | Scoped to one playback session, cleared after `media.stop` and on a `media.play` of another item; tested (4). |

**Refuter, on v3 (2026-12-15)**

| Id | Finding | Resolution |
|---|---|---|
| R20 | Must-fix. When `abort()` got the lock after `stop()`'s `tryLock` missed, `dropLeftovers()` and `settleWhatIsHeld` left the ramp slot with no outcome. | Both abandon the slot as `settleAll` does: the ramp `abandoned`, its points dropped, the `ramp` member cleared. Test: `stop()`'s `tryLock` misses, `abort()` gets the lock (2.3, 5). |
| R21 | Must-fix. The `Prefer: wait` rule was in the web layer, and the status can't tell resolving from installed. | The `OutcomeStore`'s `Waiter` gains a mode: until started (`POST …/ramp`: final, or a `RampView` found explicitly) and until final (everything else, `GET /v1/commands/{id}`). `CommandResponses` only passes the mode (2.9, 5). |
| R22 | R1's `on: false` rule could still fire on a stale merged event. | It arms only once a report shows `on: true` (`seenOn`) (2.6, 5). |
| R23 | R4's follow-up didn't say how it finds the ramp, or where the units come from. | A lock-free scan of the published `RampView`s by nudge id; `rebaseRamp` takes its units from `Succeeded.applied` (2.4, 5). |
| R24 | R13 left `DELETE` during `PAUSING` undefined. | 409 `conflict`, `reason: ramp-ending`: a 200 would read as "cancelled", and `conflict` already covers a state that refuses the request, so no new type (D26). liminal treats it as done (2.9, 4, 5). |
| R25 | R8 didn't name the paths that must skip internal entries. | `pendingCommandId()`, `runningBefore`, `supersedeQueued`, `status`, `sequenceOf` and the `Settler` skip them, each tested; a point's spec has no family (2.3, 5). |
| R26 | R15's conditional bean contradicted "only `config` may build it". | Restated: the starter's auto-configuration alone constructs `RampRunner`; services construct none, and only `config` declares a pacer or watch bean or depends on the runner (2.3, 5). |

**Codex, on PR #129 (2026-12-15)**

| Id | Finding | Resolution |
|---|---|---|
| C1 | P1. With only `olderThan`, a delayed older Hue ramp that installs after a newer overlapping one leaves both running. | Arbitration by acceptance sequence in both directions: at install, a ramp that finds a newer overlapping ramp already installed does not install and ends `cancelled replaced`. The orderings that make it hold under any interleaving are stated, with a test for an older ramp finishing after a newer one has installed (2.4). |
| C2 | P1. `RampWatch` ran only for the resource's own ramp, so a member's pause or outside volume change never reached the covering Sonos ramp. | `onReported` also calls the watch for every ramp covering the resource as a member, found lock-free from the published `RampView`s. The resulting cancel or rebase is deferred until after the member's lock is released (S8). Tested (2.3). |
| C3 | P1. A same-family command accepted while the ramp's starter was resolving escaped cancellation, because `onRamp` ran only at enqueue; the ramp's first point would then undo it (relight after `off`). | A **resolving** `ActiveRamp` is placed in the slot when the worker takes the ramp command, so enqueue-time `onRamp` finds it; a cancel marks it and `finish()` refuses to install (2.3). Gated-starter test. |
| C4 | P1. The same race across resources: a Hue command or `all-off` on an overlapping zone found no installed room ramp to cancel. | The same resolving ramp: the zone's `ledger.cancelRamp` on the room's queue marks it, and it never installs (2.3). Gated-starter tests for a zone `off` and `all-off`. |
| C5 | P1. `DELETE` while the starter ran answered `no-ramp`, and the ramp installed afterwards, so liminal's snooze or stop left a wake ramp climbing. | `DELETE` finds the resolving ramp, marks it cancelled and answers 200 `cancelled deleted`; `finish()` refuses to install (2.3, 2.9). Gated-starter test. |
| C6 | P1. A same-family command (a partial `light`) accepted while the ramp command was still queued, before the worker took it, escaped cancellation: C3's resolving marker was created only when the worker took the ramp. | The marker becomes **pending**, from enqueue: queued or resolving ramp commands are cancellable by every override accepted after them; a marked queued ramp is settled `cancelled` without running its starter (2.3). Gated-worker test for this ordering. |
| C7 | P1. A point already taken by its worker but paused at the Hue limiter could send `on: true` after `all-off` cancelled its ramp and swept, relighting the room; the all-off barrier skipped internal points. | A send-time fence re-reads the cancel mark after the limiter or device lock, and every cancelling override awaits the ramp's running point through a dedicated completion barrier (bounded by `max-run`) before its own call, so the override's write always lands last (2.3). Gated-point tests for `all-off`, a zone `off` and a Sonos `set-volume`. |
| C8 | P1. A pause and resume after the credits restore recalled the stop and then the start scene, cancelling the fade-back, and `media.stop` then did nothing, leaving the room dim. | Once the session has restored the item, `media.pause` and `media.resume` do nothing, so the fade-back runs to its end; OD6 is narrowed to the film before the credits (4). Tests for the sequence and for a pause before the scrobble. Superseded by the owner on 2026-12-15 (OD6b): a pause after the restore recalls the stop scene; only `media.resume` does nothing. |
| C9 | P1. A detached `HOLD` queued by `DELETE` behind a delayed worker could run after a later command on an overlapping zone and overwrite its brightness and mirek; holds were dropped only by commands on their own group. | Every cancel path also supersedes the holds it reaches: own group, overlapping groups, `all-off` and shutdown. Queued holds are dropped; running ones get the C7 send fence and completion barrier, so the later command lands last (2.9). Gated-worker tests for both cases. |
