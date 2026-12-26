# Step 9g: liminal moves onto home-control

liminal is the owner's wake-up and sleep app (`~/IdeaProjects/liminal`, Java 25, Spring Boot, Quartz, React). This is
the detailed plan for step 9g of `docs/STEP-9.md` §4. Where the two differ, this file is right. The code described is
liminal `origin/main` at 153e5a0. Nobody uses liminal yet, so there is no cut-over and no data to carry.

## 1. What changes, in one paragraph
liminal stops talking to speakers, the Sonos cloud, Spotify and the Hue bridge. It asks sonos-service and hue-service to
play a favourite and to run ramps, follows their event streams for progress, and keeps only what is its own: users,
alarms, the schedule, snooze, notifications and its screens.

**The rule that ranks every choice:** a silent failure at alarm time is the worst outcome. A wake that cannot play is
retried, and somebody is told.

## 2. Changes from STEP-9 §4
| STEP-9 said | Now | Why |
|---|---|---|
| Play `POST …/stream` with Classic FM's web address | Play a Sonos **favourite**: `POST …/favourites/{alias}` | The relay (ADR-0037) covers favourites only, a public address may carry adverts, and BACKLOG forbids it for Calm |
| Skip the play at sleep when the room is `PLAYING` | Skip it when the room is `PLAYING` **and** its group is exactly the configured rooms | Otherwise a room nobody chose is faded and paused, or a chosen one is left out |
| Ramp posted straight after the play | Ramp posted once the music is known to be playing (3.4) | A failed play must not leave a ramp climbing on a silent room |
| A restart of liminal loses its sessions | Wakes are saved in the database, and fades are taken up again from the services' `ramp` members | An alarm that was still starting must not be lost, and Stop and Snooze must still work |
| Shutdown (today's code) pauses the speakers | Shutdown sends nothing | Deploying liminal must not stop the music |

## 3. Design
### 3.1 Package `homecontrol`
- `HomeControlSonos`, `HomeControlHue`: `RestClient` on the JDK client, 2 s connect, 12 s overall, `X-Client-Id: liminal`,
  `Prefer: wait=10`. No Resilience4j: a circuit breaker that opens at alarm time is a silent failure.
- Every call returns one of four results, so no caller reads a status code. The mapping is total: anything not listed is
  `Unknown`.

  | Result | Answers |
  |---|---|
  | `Done` | 200 `succeeded`; for a ramp also 202 `running` with `Preference-Applied` |
  | `NotApplied` | connection refused or never made (a connect timeout), 503 at acceptance, 409 `stale`, 429 `queue-full` or `rate-limited` |
  | `Refused` | 400, 404, `unplayable`, `no-playable-uri`, `fixed-volume`. It may still be temporary: just after a restart a service answers 404 for a good favourite until it has read the list |
  | `Unknown` | everything else: a timeout once connected, a 202 without `Preference-Applied`, `abandoned`, `device-timeout`, `device-error`, `group-changed`, `regroup-mismatch`, `api-disabled`, 500, 200 with `cancelled` or `superseded` |

- An `Unknown` is settled before anything is sent again. With a command id, `GET /v1/commands/{id}` is read until it has
  ended. Without one, liminal waits out the 30 s a command may run. Then it reads a fresh `GET /v1/state`, and the command is
  over only when that resource's `pendingCommandId` is null too, because the 30 s start when a command starts to run and it
  may queue first. The follower's copy is never used to decide this.
- A failure that carries `Preference-Applied` (except `abandoned`) has already ended, so there is no 30 s wait, only the fresh
  state.
- **A ramp is settled when it is installed, not when it ends**, because its command stays `running` for the whole fade.
  While waiting, with or without a command id, liminal also reads a fresh state: a `ramp` member on that resource with this
  session's key and this post's `startAt` and target is `Done`. `running` without that member means it is still being
  installed, so the wait goes on.

- `HomeControlEvents`: one follower per service, on its own virtual thread. It resumes with `Last-Event-ID`, reconnects
  after 45 s of nothing, the response headers included, with a wait of 1 to 30 s, replaces its state on a `snapshot`, and reports `epoch` changes. It
  holds the latest state per resource and is the only source of progress.
- A service that is down never makes liminal's own health check fail; it shows as a banner (3.6).

### 3.2 Sessions
A session is one sleep or one wake. Ramp keys carry its identity: `sleep-<userId>-<start>`, `dusk-<userId>-<start>`,
`wake-<alarmId>-<firing>` (times in epoch seconds), the wake key being the same on Sonos and Hue.

- **Stop always wins.** Stop (and Snooze, disable and delete) marks the session cancelled, then sends its calls at once on
  its own thread. The starting thread checks the mark after **every** call; if it is set, it sends the stop calls again. A
  `pause` queued behind a slow play goes stale after 5 s, so `pause` is repeated until it succeeds, or a fresh state shows
  the room not playing with nothing pending. If it has not landed in 60 s, the user is told.
- **One session per room.** A newer start in a room ends any older session there, whoever's it is. The older one sends
  nothing more.
- **Taking up again.** On the first `snapshot` that lists the rooms (a service's first one holds only its status), a ramp
  whose key has one of its forms, and whose user or alarm exists, becomes a session again. Other clients' ramps are never
  touched. A snapshot without a session's ramp, in the same epoch, ends that session's tracking.
- **A service restart** (new `epoch`): liminal waits until the room is listed and online. A sleep re-posts the last seen
  `ramp` member as it stands (`from`, `startAt` and `durationMs` belong together after a volume nudge); if its end has
  passed, it sends the end action (pause, lights off). A wake goes back to 3.4's loop, then re-posts its ramp the same way,
  or sets the target volume if the end has passed.

- **Only the chosen rooms.** Before a Sonos ramp is posted again, or a room is paused or set by a fallback (after a
  cancelled ramp or a service restart), a fresh state must show the group's `members` to be exactly the session's rooms. If
  not, somebody has regrouped them: the session's Sonos part ends, nothing more is sent to that group, the lights carry on,
  and the user is told by push. The check is made again at the original end, before the late pause or volume. Stop pressed by
  a person is not a fallback and still pauses.

**How a ramp may end** (the last row only after the check above):

| Outcome | Sleep | Wake |
|---|---|---|
| `succeeded` | over | over |
| `cancelled`: `paused` | over, lights carry on | over, with a push unless liminal paused it. Within 2 minutes of a new epoch, back to the loop |
| `cancelled`: `replaced`, `overridden`, `deleted` | over | over; the volume stays as somebody left it |
| `external-change`, `device-offline`, `resource-gone`, `failed`, `ramp-limit`, any other | post it again once with the same key, `startAt` and curve; then pause the room at the original end, and push if that fails | post it again once; then set the target volume at the original end, and push if that fails |

### 3.2a What the engine's reviews settled (2026-12-24)
Two reviews of L3a's code found that starts and ordinary stops were sound, and that what follows once the music plays was not.
**Where this section and 3.2 to 3.4 differ, this section holds.**

**Whose group it is.** One rule replaces "exactly the session's rooms" everywhere: the group is **ours** when no room in it that
is *online* is one we did not choose. An offline member makes no sound and does not count. A chosen room that has dropped out
does not count either. Only a room nobody chose, online and in the group, means that somebody has regrouped it.

**A session is saved whole, for sleep and wake alike,** before its first call: its owner, rooms, favourite, lights, levels, curve,
start and end, and later whether its music has started and whether it was stopped. So:
- nothing is looked up again once it has started, and changing the settings does not touch a running session;
- at start-up every session whose end has not passed exists again at once, before any follower has reported. **Stop and Snooze
  work from that moment**, and a stop is saved, so a restart straight after it does not undo it;
- a fade still running is recognised by its key and followed. If the first full snapshot shows none, the session goes on as after a
  service restart: a sleep posts its fade again as it would stand now, a wake goes back to its loop. This is also how a
  power cut is survived;
- a sleep whose end passed while liminal was down gets its pause and lights-off, if at most an hour has passed, the group is ours
  and it still plays the favourite. An older one, or an older wake, ends with a push;
- if the save fails, or the settings cannot be read when an alarm fires, that is tried again on the session's own thread until the
  deadline, with the same pushes as for missing music. A wake starts without its save if the settings can be read.

**A wake looks after its music until its end:** the end of the fade, or 10 minutes after the music started if that is later.
- It has lost its music when, for 30 s, no online room of it is `PLAYING` or `TRANSITIONING` the favourite. It then goes back to
  the loop with the rooms that are online, and posts its fade as it would stand now.
- **Who stopped it.** A stop with a `byCommandId`, from the deck or any other client, is a person's: the wake is over. An unexplained
  one is a lost speaker or a press in the Sonos app, which look the same. **The music is started again once, with a push. A
  second unexplained stop ends the wake,** with a push. This holds after a service restart too, in place of the 2 minutes of 3.2.
- The loop's goal also needs that no ramp with another key is on the coordinator: an older sleep's fade would end the alarm. A play
  with a `volume` cancels it.
- A play that `Unknown` or `Done` answered is given its 20 s before the deadline is applied, and a run taken up late has at least 3
  minutes. `TRANSITIONING` with the right favourite is given up to 60 s.
- When the group is ours but holds an offline room, a play with `members` fails, because the service first tells that room to leave.
  Then each online room's `volume` is set, and the favourite is played without `members` or `volume`.

**Nothing waits for ever, or in silence.**
- A service that cannot be read for 2 minutes during a wake's fade, or 10 during a sleep's, is told by push. Tracking never outlives
  the fade's end by more than 2 minutes without a fresh read.
- A sleep's last pause is tried for 30 minutes. A wake's fade that cannot be posted is told after 60 s.
- At the end of a wake each online room gets its target volume on its own, whatever happens to the others.
- **An end action never overrides a person:** it is sent only if the group is ours, it still plays the favourite and the volume is
  what liminal last saw of its fade. `superseded`, or `stale` behind a newer command, is done.
- For lights, `external-change` means a switch or the Hue app: the light part is over, as after an all-off.

**Stop.**
- It is heard at any time until an hour after the session ended, for sleep as for wake. A state that cannot be read, or is
  `TRANSITIONING`, is read again for up to 60 s, then "could not stop" is pushed. Only a positive answer, that other
  music plays, that the group is not ours or that it is quiet, drops the stop. The caller learns which.
- It covers every room this session sent a play to, not only the present coordinator.
- One set of stop calls per target at a time, however often it is pressed. Nothing but "could not stop" is pushed after it.
- The calls go out before the stop is saved, so a slow database does not delay them.

**A newer session takes only what it uses.** The older one keeps, and finishes, what is left: rooms it no longer shares are paused
(sleep or a stop under way), lights it no longer shares go on. This is per room and per light, also for the same owner. The newer
one waits, for at most 15 s, until the older one's call to a shared room has returned, before its own first call there.

**Threads.** Pushes, screen news and database work never run on the thread that starts, plays or stops music, and never under a
lock. The state of a session (starting, started, stopped, replaced, over) is one value changed in one step. Elapsed times are
measured on a monotonic clock; only start, end and deadline use the wall clock. The store opens its own transactions, and disables
a one-off alarm with an update of that one column.

### 3.2b What the second reviews settled (2026-12-24)
Two more reviews, of the reworked engine. Most faults had passed the tests because the fake services were kinder than the real ones.
**Where this section and the ones before it differ, this section holds.**

**The fakes come first.** They answer as the services' sources do, and each rule names the source it copies: a ramp with a past `startAt` and
no `from` (or a mirek range without `mirekFrom`) is 400; a transport command is 503 when the room's *coordinator* is offline, unless its
`members` make the room leave that group; a member room reports its coordinator's playback; a slow command keeps the call open for the time
waited and lands by itself, whether or not anybody asks again; a ramp moves the volume; a cancelled ramp names the command that did it, liminal's own too;
after a restart rooms are listed before favourites are; every command shows in `GET /v1/commands`. A test ends only once all that is due has landed.

**A person's wish wins, and is remembered.**
- A part (music, or one light) that is over **is saved as over**, with the number of losses and the wake's end. A restart starts only the parts that
  are not over.
- Other music `PLAYING` or `TRANSITIONING` in an online room of ours means that somebody chose it: the music part is over. Only silence is a loss.
- Before silence counts as a loss, `GET /v1/commands` for the room and its coordinator is read: a pause, playpause, stop, play or regroup of
  another client since the music last sounded is a person's, with a ramp running or not. If it cannot be read, the silence counts as a loss.
- After liminal was away, a late end action for a light is sent only if the light is still as the fade last left it, and a light that is off is never
  faded again when its fade had it on.

**An end volume belongs to a fade.** It is sent only if this session's fade was seen and the volume is still what that fade last set, read afresh when the ramp
is found ended; the last volume seen is saved. An alarm with no ramp time plays, and lights, at its **target** from the start (at the start level when that is the
higher), and gets no end volume.

**A fade that starts late** has no `from` to give for a sleep. It is then posted from the level now, starting now, for the time left, and the last `ramp` member seen
is saved so that a restart can post it as it stood. Music that comes back after a loss plays at the volume the curve has reached, which past the fade's
end is the target.

**What is sounding.** A room sounds only if it *and* its coordinator are online. An offline coordinator that is not in use is left behind: the play is sent with `members`
naming the rooms in use, and only a group whose coordinator is online is played as it stands.

**Stop is dropped only when it is sure.**
- Not sure, and so read again for up to 60 s, then "could not stop": an offline room that was sent a play; a room with a `pendingCommandId` while a play of this session is unsettled;
  sound with a null favourite when ours has one. A dropped-out speaker is paused as soon as it is back within that time.
- For a pause, a level or an off, `stale` means *not applied*: look again and send it again, unless somebody has acted since.
- A saved stop is finished after a restart for an hour from when it was pressed, also when the session had ended. After that nothing is sent.
- An end action whose favourite reads null looks again in the same way.

**Between two sessions.** Every call that can change a room or a light, a stop's too, is made after checking in one step that this session still owns the target, and is marked as on
the wire until it returns, under every room it names. A newer session waits for the calls marked on every target it takes, before its first read as well as its first call,
and each of its parts waits for its own. A room left over is waited for as long as the newer session is starting; giving up is pushed. A session already over leaves nothing over.
A sleep asked for while one is running is refused, and an id is never used twice.

**Saved state.** A wake is missed only when its *saved* deadline has passed; one that rang and then ended while liminal was down is told as that, not as missed. A shutdown never saves an
end, and nothing starts after it. A one-off alarm is disabled only if its date is not after the firing. A second firing of an alarm cancels one still being read. Past the fade's end the
fresh state decides, not the follower's copy. Sessions that ended 30 days ago are deleted at start-up.

### 3.2c What the last reviews settled (2026-12-24)
Two reviews of the engine after 3.2b. Most of what they found has one cause: the engine *guessed* from a level or a time whether it, the service or a person had
acted, where it could have known. **Where this section and the ones before it differ, this section holds.**

**What is saved, so that nothing is guessed.**
- For each ramp its command id, the service's epoch, its start and length, and the last level seen. Before a ramp is posted again, or its end is sent, after a gap, that command's
  outcome is read. `overridden`, `external-change`, `replaced` or `deleted` by another ends the part. If the epoch is the same and the ramp's end has passed, the service finished it and
  nothing is sent for a light. If the epoch changed, the light must still be within the leeway of the last level seen. Until the follower has an epoch at all, the answer is "not known yet", never "changed".
- For each target of a stop, whether its call has **landed**, and whether the stop was for the lights too. A restart sends only what has not landed. A stop pressed after a session's end never touches a light,
  then or after a restart, except a lamp that an earlier stop still owes its `off`.
- When the music last sounded and when it was lost, so that a person's pause during a gap is found.
- The rooms left over by a handover, until they are quiet or given up. A restart goes on waiting for them.
- **Every change is saved, not only the first.** What could not be written is tried again every 15 s, the newest state only, until it is written or liminal stops.

**Music.**
- A fade cancelled as `paused` with nobody named is not yet a loss. What sounds now decides: silence is a loss by the rules of 3.2b; sound that is not ours, a named favourite or not,
  has the 30 s of 3.2b to turn out to be ours, and then a person chose it. Nothing is played over sound, and a wake left for sound with no name is told once.
- After a new epoch a null favourite means nothing while the catalogue lists no favourites. A stop somebody presses in that time pauses sound with no name in a room that this session sent a play to: silence is what they asked for.
  A sleep started in that time over music already playing saves the favourite of its plan, not the missing name.
- A person's volume is kept. Music that comes back plays at the level of the *saved* fade, as the person's nudge moved it, and that fade goes with the wake to another room. Once the
  fade's end has passed, it plays at the level that fade was going to. A lower level counts as a person's wish only if it was seen **after** the fade's end, and only for a room below both the target and its own cap; a level last seen
  while the fade was still rising is just how far it had got.
- A command of another client counts as a person's only if it `succeeded`. It is looked for from 10 s before the music last sounded, because the speaker's event comes after the command's end.
- For a sleep, a volume between the fade's target and the last level seen is the fade's own, on a new epoch too.
- The new session's play is never skipped because of a state read within 2 s of the end of an older session's pause.
- A resumed sleep whose play is refused as `stale` reads the state until its favourite shows, because the play it sent before the restart may still be queued. A
  pending command is given up to 90 s for that (2026-12-25). Other music is left alone as before.

**Stop.**
- The time of the press is in memory before anything is sent, is given to the workers, and is saved after. A second press counts from its own time and is told of its own failure.
- "Somebody has acted since" applies to a sleep's `off` alone, and only when our own ramp is no longer on the light. A wake's rising ramp is always taken off.
- All targets, of all the sessions the press stops, are counted before the first worker starts, in the same change that records the press.
- A room left over is a target like any other: the newest reason for it (stop, or left to which session) is kept in the state and used by each new look. It is waited for only while the newer session's
  *music* is starting. A stop pressed on top of it, or taken up again after a restart, keeps the newer session it was left to, so a room that is still grouped with it goes on being waited for.

**Between two sessions, and at the start.** The rooms and the permission to act come from one reading of the state; a wake that loses its first room goes on in those that are left. A wake whose music part is over is
not "missed", and its lights go on. A failure of several parts is told once.

**The fakes** also do this, as the services do: a stop or another source from outside cancels the ramp as `paused` with nobody named; the state changes up to a second after the command's end; another client's command can
fail; favourites can stay away after a restart; `GET /v1/commands` lists final outcomes only, for ten minutes. A stop's worker is also tested running **before** `stop()` has returned.

### 3.3 Sleep
1. If the first room is `PLAYING` and its `members` are exactly the configured rooms, skip the play. Else play the favourite
   with explicit `members` (`[]` for one room) and no `volume`.
2. Sonos ramp: `to: 0`, the chosen curve, `durationMs` of the sleep minutes, `thenOff: true`, `from` omitted.
3. Each Hue room: `cubic`, `to: 0`, mirek 222 to 500, the sleep minutes plus 10, `thenOff: true`, `from` omitted.
4. Stop: `pause` the room, `off` for each Hue room.

The lights and the music are separate: a failure of one never stops the other. The session ends when both have ended. If the
play fails, the user sees `sleep:failed` with the reason; it is not retried, because the person is there.

### 3.4 Wake
**Saved first.** Quartz fires `AlarmJob`, which saves a `WakeRun` (alarm, firing time, deadline 10 minutes on, phase) before
any call, disables a one-off alarm in the same transaction, starts the session and returns. On start-up liminal resumes every
unfinished run inside its deadline, and also starts any firing it slept through that is under 10 minutes old. For an older
one it sends "your alarm was missed". So neither a restart nor a crash can lose a wake silently.

**Lights** go first and on their own: a `wake` ramp per Hue room from the start to the target level, retried until the
deadline. When the start is at or above the target, or there is no ramp time, `PUT …/light` at the start level instead,
because a ramp from a level to itself is refused.

**The music is a loop towards a goal**, not a list of steps. Every 15 s, until the goal is met or the deadline passes:
1. Settle any `Unknown`, then read a fresh state.
2. The rooms to use are the configured ones that are online. The first of them is the coordinator. One dead speaker never
   silences the others; a push names the missing rooms. If none is online, wait.
3. The goal: the coordinator is `PLAYING` the wake favourite, its `members` are exactly the rooms in use, none is
   `muted`, and either this run's own play succeeded or every volume is at least the start level (or the room's cap).
4. Not met: `unmute` each muted room, and play the favourite with `members` and `volume` at the start level. A `Refused`
   favourite is tried again like any other failure, so a temporary 404 still comes right. Nothing else is played instead.
5. A play that succeeded has 20 s to show `PLAYING` before it is sent again.

A push goes out after 60 s without music ("still trying"), and another if the deadline passes. Once the goal is met, a room
that comes back online is left alone.

**The ramp** is posted then: `wake`, `from` the start level, starting now, so the wake is gentle however late it began. An
alarm with no ramp time, or a start at or above its target, gets none.

**Snooze and stop:** `pause` the room (3.2), and `DELETE` the ramp on each Hue room by its key; 404 `no-ramp` and 409
`ramp-ending` count as done. Lights stay where they are.

**Existing bugs to fix here:**
- Snoozing a one-off alarm never rings again: the first firing disables the alarm as it ends, and the snooze's firing skips
  a disabled alarm. The snooze job carries its own mark, so it rings whatever `enabled` says.
- Disabling or deleting an alarm leaves its snooze pending, and after a restart Stop cannot cancel one, because it looks in
  memory. Cancelling uses the Quartz key `snooze-<alarmId>`, and the snooze shown on screen is read from Quartz.

### 3.5 Settings and data
- `PlaybackConfig` keeps: the wake and sleep favourite keys, the ordered room keys (the first is the coordinator), Hue group
  resources (`rooms/…` or `zones/…`), names for display, the Sonos and Hue switches, sleep minutes and curve. Everything for
  Spotify, OAuth, households, the bridge and tokens goes.
- The pickers read each service's catalogue through liminal's backend. Favourites are those of type `radio` that are
  `playable`. Only **pinned** keys are safe across a rename, so an unpinned choice shows a note naming the pin to add.
- Saving checks every key against the catalogue. A zone with a room inside it is refused, as today.
- The alarm screen shows a room's volume cap when a target is above it. The service clamps the volume; the lights use the
  number as entered (OD7).
- **A new, empty database.** `ddl-auto: update` never drops a column, so the old one would keep a Sonos token, a Spotify
  token and the Hue key, and Quartz's stored jobs would name classes that no longer exist. The compose file moves to a new
  volume name. The owner registers again, and deletes the old volume when content.

### 3.6 Screens
The screens show `volume`, `startAt` and `endAt` in place of step counts (3.9). The struggling push goes
out at 5 `failures` in a row and "recovered" when they return to 0. A banner appears when a service is unreachable, a chosen
room is offline, or a chosen favourite or light is missing from the catalogue.

### 3.7 Reaching the services
liminal's container is on its own Docker network, so it reaches the host's 8781 and 8782 through the network's gateway, and
the firewall blocks that today. The compose file fixes the subnet, so the address never moves, and the base URLs use the
gateway's **IP address**: home-control's Host check refuses names that are not on its list. The owner adds one firewall rule
per port for that subnet. A start-up log line says whether each service answered.

### 3.8 Deleted
The cloud Sonos stack and its public callback, Spotify, both OAuth flows (and `AuthController`'s half of them), `HueService`,
the fade calculators and step jobs, the Test Bench screen and its fault injection (it injects faults into clients that no
longer exist), Resilience4j, `SonosClientTimeoutConfig`, both `local-repo` libraries and the unused environment variables.
With them go what refers to them: the `Dockerfile`'s copy of `local-repo`, the public paths in `SecurityConfig`, the entries
in `dependabot.yml` and `codeql-config.yml`, `mock-server.cjs`, and the pom's repository, AOP and analysis entries.

### 3.9 Wiring the engine into the app (2026-12-24)
L3 is built as three pull requests: **L3a** the engine, **L3b** the backend, **L3c** the screens. L3b and L3c meet only at the API
below, so they can be built side by side; between their merges the app on `main` is not usable, which is fine because nothing is
deployed before L4.

**Start and stop, in this order.** Quartz does not start by itself. Once the app is ready: `SessionEngine.resume()`, then the two
followers, then the schedules are checked (below), then Quartz starts. At shutdown Quartz stops first, then `shutdown()`, then the
followers. A step that fails is logged and does not keep the later ones from running; a check that failed is tried again every 15 s until
it works. **If Quartz itself cannot start, the app exits with an error** and compose starts it again: a second `start()` in the same
process would skip Quartz's own recovery and lose firings.

**A firing that liminal slept through** must reach `WakeRuns.fire` with the time it was *due*; that is what decides between ringing
late and "missed".
- Alarm and snooze triggers use Quartz's ignore-misfire policy, which keeps the due time (fire-now replaces it with the present).
- After a long absence a repeating alarm then fires once for each day missed. A firing whose *next* one is already past too does
  nothing, so only the last is rung or told.
- The start-up check must not replace a trigger that is still right, or the missed firing is lost with it. Each job carries what it was
  built from (date, time, days in week order, type, zone). It is rebuilt if that differs, if the job **or its trigger** is gone, or if
  the trigger is in state `ERROR`. Jobs without an enabled alarm go, except a pending snooze.
- A snooze due while liminal was down follows the same rule: under 10 minutes late it rings, older is told as missed.
- `AlarmJob` asks for recovery and returns only once its firing is saved, cancelled or given up, so a crash in between fires it
  again. Quartz's instance id is fixed, because recovery looks for it.

**`AlarmJob`** checks that the alarm exists and, for a scheduled firing only, that it is `enabled`; then calls `fire`.
An alarm's time is kept to the minute. A scheduled firing carries the mark of what its job was built from, and rings only if the alarm still has it,
so one that was moved does not ring at its old time. A snooze, and a firing recovered after a crash, carry no mark and ring.
If the alarm cannot be read, it fires all the same with the user id kept in the job, because `WakeRuns` reads on until its deadline.
A firing cancels a pending snooze of the same alarm. For one alarm, that check with its `fire`, and every snooze, stop, disable and
delete, take turns on one lock. No service is called under the lock.

**What was called off does not ring** (2026-12-25), even with the database slow or gone. Stopping, switching off, deleting and cancelling
a snooze are remembered in memory with the time they were pressed. That reaches a firing that was due by then and a snooze that was set by
then, never a later one; so each snooze's job carries the time it was set. Switching off and deleting count only once they are saved.
- A snooze that could not be cancelled is owed, and the schedule check tries again.
- On these paths the database, the schedule and the lock are each waited for no longer than 5 s. A firing that cannot get the lock goes on without it,
  and one that cannot read its alarm rings. A Stop tells the engine first, and answers with the engine's outcome if the database does not.
- Known limit: a call-off the database never took is forgotten in a restart, so that alarm or snooze can still ring after one.

**An alarm and its schedule change together.** The row and the Quartz job are written in one transaction, which Spring's Quartz job store
joins: an alarm shown as on is always scheduled. A running wake is stopped after the commit. Creating, changing or enabling a one-off
whose time is past is refused, as is a repeating alarm with no days.

**Snooze** (9 minutes) is Quartz job `snooze-<alarmId>`, carrying its own mark. Only a wake that is live or being started can be snoozed; else
409. The new job is committed first, then the wake is stopped: if it cannot be stored, the music plays on and the
answer is an error. Pending already: 409. Stop, disable and delete each cancel the snooze **and** stop the wake, and a failure of one
does not skip the other. What is pending is read from Quartz; while that cannot be read, the screens keep what was last read. Changing an alarm's time leaves a running
wake alone.

**Alerts must arrive.** Today none can: the app never gets the public key it needs to subscribe, and its service worker shows nothing when
a push comes. L3b serves the key; L3c adds a service worker with `push` and `notificationclick`. The push service's answer counts:
2xx is delivered, 404 or 410 deletes that subscription, anything else is logged and is not a delivery.

**Signing in.** A token outlives the database it was made for, and user ids start again from one. So a token must name a stored user by
both id and username, or the answer is 401. A database that fails, or takes over 1 s, lets a signed token through, so that Stop still works.
The new database is deployed with a new `JWT_SECRET`, which signs everybody out.

**Settings.** `PlaybackConfig` is changed as 3.5 says. Saving checks against the catalogue only what differs from what is saved, so the sleep
minutes can be changed while a service is down. The names shown are the catalogue's, never the caller's. A service that is switched on needs
its choices: Sonos a room and the favourite in question, Hue a room or zone. A wake with Sonos on but no room or favourite still runs its
lights, and pushes that there is no music as it starts; not if it was stopped before that.

**What L3b adds to the engine:** a wake whose music cannot be started reaches the observer, not only the push; `WakeRuns` tells whether a
firing is pending, and stopping one, or a pending snooze, counts as `STOPPING`; `sessions()` also returns those that have ended but can still be
stopped, with their phase and target volume.

**The API**, all JSON, errors as `{"error": "<sentence for a person>"}` with `fields` for a bad field, as today:

| Call | Answer |
|---|---|
| `GET /api/config` | `{sonosEnabled, sonosRooms: [{key, name}], wakeFavourite, sleepFavourite: {key, name} or null, sleepMinutes, sleepCurve, hueEnabled, hueGroups: [{resource, name}]}`; `sleepMinutes` is 5 to 90, `sleepCurve` is `linear` or `logarithmic`, `resource` is `rooms/<key>` or `zones/<key>` |
| `PUT /api/config` | The same shape, whole; names are ignored. 200 with what is now saved, as `GET` shows it. 400 with `fields` for an unknown, unplayable or non-radio choice, or a zone with one of its rooms; 503 if a changed key cannot be checked, and nothing is saved |
| `GET /api/catalogue` | `{sonos: {available, rooms: [{key, name, volumeCap, pinned}], favourites: [{key, name, pinned}]}, hue: {available, rooms: [{resource, name, pinned}], zones: [{resource, name, pinned, rooms}]}}`; always 200, with empty lists where `available` is false. `volumeCap` may be null. A zone's `rooms` are the resources it may not be chosen with |
| `POST /api/sleep/start` | 202; 409 if one is running, nothing is switched on, or a choice is missing |
| `POST /api/sleep/stop`, `POST /api/alarms/{id}/stop` | 200 `{outcome}`: `STOPPING` (also when the end is not known within 3 s), `NO_SESSION`, `QUIET`, `OTHER_MUSIC`, `REGROUPED` or `COULD_NOT_STOP` |
| `POST /api/alarms/{id}/snooze` | 200 `{alarmId, restartAt}` or 409 |
| `DELETE /api/alarms/{id}/snooze` | 204 |
| `GET /api/notifications/key` | 200 `{key}`, null when alerts are not set up on the server |
| `DELETE /api/notifications/subscribe` | `{endpoint}`; 204, also when it was not subscribed. Used to turn alerts off, and at sign-out |
| `POST /api/notifications/test` | 200 `{devices}`, how many it was delivered to; 0 is an answer, not an error |

`fields` is an object from the JSON name of the field, such as `sonosRooms` or `date`, to a sentence. A push carries `{title, body}`.

The other alarm calls, `/api/users`, `/api/auth/login` and `register`, the event ticket and `/api/notifications/subscribe` stay as they are.
`GET /api/sleep/active`, `GET /api/alarms/active`, the service toggles, devices and households are removed. Another user's alarm is 404.

Events on `GET /api/events` are three. **`state` is the whole picture**, sent on connecting and whenever anything in it changes, built afresh each
time and in order for each user, so no late event can hide an alarm that is ringing. Times are ISO instants:

| Event | Data |
|---|---|
| `state` | `{sleep: Session or null, wakes: [Session with alarmId], snoozes: [{alarmId, restartAt}], banners: [{kind, name}], alarms}`, where Session is `{phase, volume, targetVolume, startAt, endAt}` |
| `sleep:failed` | `{reason}`; the lights may still be fading |
| `wake:failed` | `{alarmId, reason}` |

- `phase` is `STARTING`, `RUNNING`, `STOPPING` or `ENDED`. An ended session stays for the hour in which it can still be stopped, unless its stop
  has landed. `wakes` holds at most one per alarm, the newest; stopping it stops an older one too. A wake's radio plays on after its fade, and there must be a Stop button for it. The screens offer Stop in every phase, and
  Snooze only in the first two.
- `alarms` is an opaque mark that changes whenever the user's alarms do; a screen that shows them reads the list again (2026-12-25). Null until they have been read.
- `volume`, `startAt` and `endAt` are null while not known. `targetVolume` is what the session was started with; null for a sleep.
- Banners: `SONOS_UNREACHABLE`, `HUE_UNREACHABLE` (after 30 s, only for a service that is switched on), `ROOM_OFFLINE`, `ROOM_MISSING`,
  `FAVOURITE_MISSING`, `LIGHT_MISSING` (not in the catalogue), and, while an alarm is enabled, `NOT_SET_UP` (a service that is on lacks a choice)
  and `NO_ALERTS` (no device subscribed, or no key on the server), and `STOP_FAILED` (below). `name` is null where the kind names nothing.
- `STOP_FAILED` says that a stop did not reach a room or a light, one banner for each. Its `name` is ready for a sentence, "the Bedroom speaker" or "the Bedroom lights", from the last catalogue read, else the key. It goes
  when a later stop lands there, when a newer session takes the room or light, or when the session leaves the list, an hour after its end; pressing Stop again
  does not clear it by itself. After a restart a stop that had not landed is sent again if it was pressed within the hour, and the banner comes back if
  that fails too. A room left over by a handover is not reported after a restart.
- `endAt` of an ended session is when it really ended, or null if that is not known.
- Every `reason` and `error` is a sentence for a person, never the engine's code. A code without a sentence reads "Something went wrong with the music."
- They come from the followers' states and the last catalogue read, which is read again on every snapshot, when a service says it changed, and
  until a read succeeds.
- Sending an event never blocks the engine: a browser that does not read is dropped.

**The screens** get a new ticket when the event stream closes for good, because a ticket lasts 60 s and the browser's own retry
would be refused. All that shows a session comes from `state`, never from a button press. Known limit, said on the alarm screen: a
repeating alarm between 01:00 and 01:59 does not ring on the Sunday the clocks go forward.

**Compose.** A new volume name for the database, a fixed subnet for the app's network in `.env` (no house address in the repository), and
`HOME_CONTROL_SONOS_URL` and `HOME_CONTROL_HUE_URL` at its gateway. The app refuses to start under `prod` when either is unset. One
start-up line per service says whether it answered.

## 4. Pull requests
| | Repository | Contents |
|---|---|---|
| L1 | liminal | `homecontrol`: clients, results, follower. The new package joins the ArchUnit layers and PIT's scope, and PIT runs on pull requests, as in home-control. Consumer pacts: both catalogues, `snapshot`, `GET /v1/state`, a favourite with `members: []` and with `members` and `volume`, its 404, 409 and 503, `unmute`, `PUT …/volume`, `PUT …/light`, and reading a command's outcome. Not used yet |
| L2 | home-control | L1's pact files and their provider states; `docs/SETUP.md` §5 gains the firewall rule for a client in its own Docker network |
| L3a | liminal | The session engine, sleep and wake (3.2 to 3.4), not wired in yet |
| L3b | liminal | The backend (3.9): Quartz, snooze fixes, controllers, settings, events, compose; and everything that uses a removed `PlaybackConfig` field is deleted with it, since it would not compile |
| L3c | liminal | The screens against 3.9's API, and what the frontend no longer needs |
| L4 | liminal | The independent leftovers of 3.8 (Resilience4j, `local-repo`, build and workflow entries) and the documents |
| L5 | liminal | The standards pass over everything that is left (4.1), in as many pull requests as it needs |

L1, L3a and L3b are foundational: two review lenses each before the PR opens. home-control's merge rules apply to all. Nothing
is deployed on the new database before L4 has merged, because `ddl-auto: update` would keep columns that L4 no longer fills.

### 4.1 The standards pass (owner, 2026-12-24)
Once the old code is gone, everything that is left meets home-control's bar, the old code as well as the new. Until then each
pull request leaves the files it touches as clean as it can, and code that is about to be deleted is not polished.
- **SonarCloud:** the owner creates the project and the `SONAR_TOKEN` secret; the build sends the analysis with coverage. As
  soon as it reports, no pull request merges with an open issue. L5 brings the whole project to zero, frontend included, by
  fixing and not by suppressing. liminal's rule that the failing check is ignored is then removed.
- **Gates**, each a hard failure with no allowlist left: JaCoCo per class at 95% lines and 90% branches, 90% of changed lines,
  Checkstyle with the metrics limits, SpotBugs with FindSecBugs, ArchUnit, dependency analysis, and PIT over all packages at
  home-control's threshold with the survivors read. The frontend gets coverage floors that match.
- **Existing suppressions**, exclusions and accepted findings are each fixed, or put to the owner with the reason.
- **The rest:** `docs/NITS.md` emptied, the known-defects list in `CLAUDE.md` fixed or closed, the open Dependabot pull requests
  dealt with, and branch protection proposed to the owner with the checks it should require.

**Going live** (after L5, and after home-control's relay is released and checked): the owner adds the firewall rules, sets a new `JWT_SECRET`, deploys, registers,
picks favourites and rooms, and turns on alerts on each phone. The new database holds no push subscriptions, and without one
every alert in this plan is silent: a banner says so while an alarm is enabled and no device has alerts on, and Settings
has a "send a test alert" button. Checks, asked for first because they can be heard: a 3-minute sleep, a 3-minute wake with
lights, a snooze, a stop during the start, a liminal restart mid-fade, and an alarm with sonos-service stopped.

## 5. Tests that matter
Against a fake service (JDK `HttpServer`), with an injected clock and no sleeps:
- Stop at every point of a start, including while a slow play is on the wire and the first `pause` goes stale: the room ends
  paused and no ramp is left. The same for disable and delete.
- Wake with the service refusing, timing out, answering `stale`, 404 at first and then well, and finishing a play after the
  10 s wait: the music plays, and was started once.
- Music already playing the same favourite in one room, quietly: not mistaken for a wake.
- One room of two offline, the first room offline, a room muted.
- liminal killed before the play, between play and ramp, and mid-ramp; and down at the alarm time for 5 and for 30 minutes.
- The pushes at 60 s, at giving up and for a missed alarm; a failed push does not stop the retries.
- Every row of the ramp outcome table, for sleep and wake. A failed light never stops the music, and the reverse.
- A one-off alarm snoozed rings again. Disable, delete and Stop cancel the snooze, also after a restart.
- A ramp whose installation outlasts the 10 s wait, and one whose response is lost: settled as `Done` while it still runs.
- A room added to, or taken from, the group mid-fade, and between the second failure and the original end: no ramp, pause
  or volume is sent to the changed group, for sleep, wake and a new `epoch`.
- Two sessions in one room; another client's ramp left alone.
- A new `epoch`: a first snapshot with no rooms, a room that plays for a moment and then stops, a ramp nudged before, one
  past its end, and a cancelled session.
- The follower: resume, snapshot replacing state, silence, a service down at start.

- **For 3.2a:** each of its sentences has a test. The fakes are as strict as the services: a command to an offline room fails, a
  play with `members` fails when one that must leave is offline, a regroup cancels a ramp, a follower stops hearing when its
  service is down, and `ramp-ending` occurs.
- Real threads, held at latches and never by sleeping: an older session's call held on the wire while a wake starts; a stop during a
  play followed by a session in another room; a stop while the database hangs; a push that hangs while another alarm fires; a stop
  before the first snapshot; one firing begun twice at once; and every order of a session's state changes.

- **For 3.2b:** each of its sentences has a test, and every finding of the second reviews has one that fails without its fix. The fakes' rules are tested on their own.
- **For 3.9:** liminal down over an alarm for 5 minutes, for 30 minutes and for three days, with the real Quartz job store: rung once, told once,
  told once. A restart between a snooze and its ringing, and a crash between a firing and its save. The database lost just before Quartz
  starts. A trigger in `ERROR`. A one-off's date changed with the reschedule failing. Stop and disable against a firing just beginning. A new
  wake of an alarm whose old one is ending. A wake that has ended with its music playing. A push that is answered 410. A save while a
  service is down. A browser that never reads while a wake starts.

## 6. Owner decisions (2026-12-23)
1. If the chosen favourite cannot play at wake time, liminal keeps trying it and **alerts**. It plays nothing else instead.
2. Settings offers radio favourites only, because a playlist can end mid-wake (the plan's default, not objected to).
3. The Test Bench is deleted (the plan's default, not objected to). Done on 2026-12-24, ahead of L1 (liminal PR 164).
4. Once the old code is gone, all of home-control's standards are applied to what is left of liminal, and each pull request
   until then cleans as thoroughly as it can (2026-12-24).
5. A wake whose music stops with no known cause is started again once (the plan's default, put to the owner on 2026-12-24).

## 7. Review log
2026-12-23, two lenses (reliability; facts and buildability), 23 findings, 5 of them raised by both. All folded in. The
largest changes: a wake is saved before its first call; its music start became a loop towards a goal read from fresh state;
the four results became total, with a 404 no longer final; the ramp outcome table; and L3 and L4 redrawn so each compiles.

2026-12-24, Codex on PR 169, two findings, both folded in: an `Unknown` ramp is settled by its installation, and a changed
group is never faded or paused by a fallback.

2026-12-24, two lenses on L1's code. They corrected this plan in 3.1: a command may queue before its 30 s start, a failure can be
known to have ended, a connect timeout sent nothing, and a resumed quiet stream sends no headers until its first heartbeat.

2026-12-24, two lenses on L3a's engine (what the person experiences; concurrency, state and tests): 10 must-fix and 24 should-fix
findings, several raised by both. They are settled together in 3.2a. The largest changes: a session is saved whole and exists again
at start-up; a wake looks after its music until its fade ends; one rule says whose group it is; and a newer session takes only
the rooms it uses.

2026-12-24, section 3.9, one lens (lost alarms and unstoppable music; Quartz's behaviour checked in its code), 14 findings, all folded in. The main
changes: alerts that no phone could receive; a Stop button for a wake whose fade has ended; one whole `state` event in place of six partial ones;
an alarm and its schedule saved together; and firings that survive a crash.

2026-12-24, the reworked engine, two lenses (the person in bed; concurrency, saved state and tests), 22 must, 13 should and the weak tests, several found by
both. Settled in 3.2b.

2026-12-24, the engine after 3.2b, the same two lenses: 3 must, 21 should. One root cause, the engine guessing who had acted; settled in 3.2c.

2026-12-25, one lens on the fixes for 3.2c: most of the earlier findings fixed, 2 must-fix and 6 should-fix left or new. Folded into 3.2c: the
level music comes back at once its fade is over, a stop on top of a left-over room, a stop while no favourites are listed, and an epoch not
yet known.

2026-12-25, two rounds on L3b's backend: 3.9 gains the `STOP_FAILED` banner and its rules, the real end of an ended session, sentences in place of
codes, and which firings are checked against their alarm.
