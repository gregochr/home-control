# Step 13: event history

A record of what the house did and who asked for it, answerable with a query: "why did the lights come on at 3 a.m.?", "how often did the radio
cut out last week?". The decision is ADR-0035: a table fed from the event streams, not a broker. The owner moved it up on 2026-12-27: it is planned
now and **built straight after music sources** (`docs/STEP-12.md`), before v1 is tagged. Reviewed through two lenses before the first PR.

## 1. The rules

1. **Optional.** If it is down, nothing in the house stops, no client waits for it, and it can never fail a deploy or the configuration's backup.
2. **A client like any other**: it follows `/v1/events` as `history`, sends no command, and no service calls it.
3. **It never pretends to know.** A time it was not listening is a gap, a change found late is marked as one, a guess is called a guess, and every answer says so.
4. **Private.** It is a record of when people are home and what they listen to: loopback only, never in the repo, a log or a test.

## 2. What is known (2026-12-27)

- About 400 Sonos and 100 Hue events on a day with little playing, read from the box; a state is 200 to 450 bytes, a stored row about 700. **Ramps are the bulk**: a Hue fade can report
  every second for its room and for each zone sharing its lights, so 30 minutes can be 3,600 events. A real one is measured in 13b.1.
- A service keeps its last 1,000 events for a client that resumes: hours on a quiet day, **about ten minutes during a fade**. A service's own restart starts a new `epoch`: what happened in between is a gap.
- After its restart a service knows its rooms only once it has found its devices. So the first snapshot may lack them, and they then arrive as ordinary `state` events.
- A `command` event is sent when the command **ends**, often after the state it caused, and does not carry its details (`recall` without the scene).
- The box: x86_64, 15 GB of memory with 10 free, 16 GB of disk free at 84% full, no `sqlite3`.
- The relay records nothing about a cut it hides. Only a rebuffer or a stop is logged.

## 3. Following streams becomes shared (13a)

deck-adapter's `events` package can't be moved as it is: it can't start from a saved position, drops `ts` and the raw data, moves its position before the caller has stored anything, and names the deck.

**13a.1, inside deck-adapter.** The package is split, with no change in what the deck does:
- **the follower**: `StreamLoop`, `StreamSession`, `StreamSink`, `LoopHttp`, `LoopProgress`, `IdleWatch`, `Freshness`, `LinkState`, `StreamSettings` (without `maxResources`), `StreamEnvironment`, and the ordering
  half of `StreamApplier` (generation, epoch, `seq`, last id) under a lock of its own;
- **the deck's half**: `ServiceName`, `Mirror`, `MirrorListener`, `ViewReader`, the views, `CommandOutcome`, and the half of the applier that fills the mirror.

They meet at one interface. The follower hands over the header (type, epoch, `seq`, `ts`, resource, the event's id) and the raw `data`, for **every** type, unknown ones too. The service's name, the client id and
the thread and liveness names are given to it. Three things are new, and the deck uses none of them:
- **a starting position.** A replay with no snapshot is then accepted if its epoch matches;
- **the position moves only when the handler returns normally.** If it throws, the connection ends and the next resumes from the last position the handler gave back;
- **pause and resume.** A paused loop counts as alive.

**13a.2, the move**: the follower and its tests go to a new library module, `platform-client`, with `git mv` and nothing else. It depends on `platform-core` only; its tests also use the starter. The fake event server
and the rig become its test jar. The proof for the deck: **its pact files don't change by a byte**, and its projection and start-up tests pass.

**The gates**: `platform-client` joins the enforcer's list of each client and `ClientRules` (ADR-0026 amended); it has its own layer, cycle and wall-clock rules and its own PIT shard, and deck-adapter's score is checked again,
as it loses its best-covered classes. An ADR for the module.

13a is in a release of its own, once the music release has run for a few days, so a fault on the deck has one possible cause.

## 4. The history app (13b)

A module `history` on port 8786, bound to `127.0.0.1`, on the starter's web part with no `ServiceDescriptor`, as admin-app is. It follows sonos-service, hue-service and music-service, each named in its
configuration. **`BindCheck` is shared first (13b.0)**: the check moves to `platform-core`, its listeners to a public package of the starter, and admin-app uses them unchanged.

### The table

SQLite in WAL mode, one file, `/var/lib/home-control/history.db`. No Spring Data, Spring JDBC or migration tool: `java.sql` only, in one package (`store`, an ArchUnit rule), the driver in `runtime` scope at Spring Boot's
version. Every statement is a compile-time constant with bound values.

```sql
event(id INTEGER PRIMARY KEY, service, epoch, seq INTEGER, ts, received, type, resource DEFAULT '', origin,
      skipped INTEGER, thinned INTEGER, data, found, UNIQUE(service, epoch, seq, resource, type))
                                                       -- all but found NOT NULL
latest(service, resource, event_id, reported)          -- the last known value of each member of each resource
stream(service, epoch, seq, last_heard, connected)     -- the position
gap(id, service, from_ts, to_ts, reason, resumed_ts)     -- to_ts may be null: see below
```

- **`event`** holds each envelope received once, as it came; the unique key makes a replay harmless. `ts` is the service's UTC time, always with three decimals, so its text sorts. A service merges a room's waiting `state`
  events for a client that is behind (ADR-0008), so `skipped` counts the `seq` numbers passed over since the last event: a query can say "sampled here". Commands and occurrences are never merged.
- **The position is saved in the same transaction as the event**, so a crash replays and never skips. Each stream's thread writes its own event and returns only when it is committed: there is no queue in memory to lose.
  `synchronous=FULL`, `busy_timeout` 5 s, `journal_size_limit` 64 MB. Reads have their own read-only connections, one short transaction each with a 5 s limit, as a reader left open stops the WAL being emptied; the
  interrupt is repeated until the read ends, and the read answers `read-too-slow`.
- **Changes are judged by member of `reported`, never by state as a whole.** After a restart a service reports a resource before it has read all of it. **It says which members it does not know yet**, in
  `reported.unknown`, an optional array of member names: null cannot say that, as it also means empty. Null and missing are the same, at every depth. `latest.reported` holds the last known value of each member.
  - A member named in `unknown` says nothing, whatever value it shows (`online` included): no change, and the last known value stays.
  - **Every other member is said**, null and missing included. A service that sends no `unknown` is taken at its word.
  - **One rule for live:** a member's difference is live only if the report of this resource directly before it, in the same unbroken stream, said that member, and the difference comes in an event. In every other case it is
    **found**, with the last moment the old value is known to have held. A difference in a snapshot is always found: no one saw it happen.
  - **The chain breaks** for a member at a gap; while it is in `unknown`; at a snapshot that lacks the resource, or has it unreadable; at an unreadable state event; and at a report with no `reported`, or whose
    `unknown` is not an array of names (such a report says nothing of any member). It mends when a report says the member again.
  - **The last moment** is when the stream was last heard before whatever broke the chain first. It is fixed then: a later gap, a new run, a restart or the clock never moves it. A member never known has none. A moment later than the
    row's own `ts` is from a clock that has since stepped back, cannot be ordered, and counts as none.
  - `unknown` itself is never compared as a change, but its rows are stored, so the record shows from when to when a member was not known.
  - Not compared: `art` (its id changes at every restart), and `desired`, `pendingCommandId` and `ramp`.
  - `event.found` is a JSON object, or null: each member found late in that row, with its own last moment, or null where that isn't known. A reader takes what it needs from it; there is no column for one moment of the row. The API of 13b.2 gives it as it is (`found: {"volume": "<time>"|null}`). `origin` says only how the row came: `snapshot` or `live`. **How to
    read it:** a member in `found` was changed unseen, and nothing about that change is live. A difference in any other member of a `live` row happened as it was seen.
- **A `state` event is always stored** (unless thinned), equal or not, and a resource's first of a run is never thinned.
- **A snapshot is not stored whole.** Each resource in it is stored if it is the resource's first row of the epoch, equal or not; if something is found changed (every difference in a snapshot is found, not seen); if its
  `unknown` differs from the last stored row's; or if that row does not show what is now known. So the stored rows alone show what each run of a service said. Missing from a snapshot means "not known", never
  "removed". Only `gone: true` says a resource left. A renamed room is one gone and one new.
- **`gap`: every snapshot writes one, whatever the reason it came**, unless its epoch and `seq` equal the saved position. It runs from when the stream was last heard to the snapshot's `ts`. An event or snapshot proves the
  stream only up to its own `ts`; a heartbeat proves it up to the time the service says in it (`:ts`), **never up to the store's clock**, and one without a time (an older service, say) leaves last heard where it is.
  That time is the service's own wall clock, only ever compared with other times of the same service. Last heard is what was heard **last**, not the latest time, so a clock that steps back does not stretch a gap, and a
  heartbeat earlier than the last event's `ts` moves last heard back to it. A time whose year does not have four digits cannot be stored as sortable text and counts as
  none. It is saved at most once a minute, at a disconnect, and by the first heartbeat after a disconnect or pause that left a pause's reason to clear. The follower sends no heartbeat before the connection's first
  snapshot, unless the connection resumed, as that would shorten the snapshot's gap.
  **A gap over a clock set back says it does not know where it ends; its ends are never swapped.** The service's clock has moved back if (a) the snapshot's `ts` is earlier than last heard, or (b) within one run of the
  store, the service's time between last heard and the snapshot is more than a minute shorter than the history's monotonic ticker's time between them (the ticker is noted whenever last heard moves). After the history
  restarted only (a) can be told. Then `from` is last heard as it is, `to` is null, and the reason is `clock-moved-back`, which wins over every other. Every gap also has `resumed_ts`, the snapshot's `ts`, never null:
  where the record goes on. In such a gap it and `from` come from different readings of the clock. Nothing is dated from before it: what the snapshot, or anything after it, finds changed has no moment (null) until the
  member has been said again. A snapshot at exactly the saved position missed nothing and writes no gap, clock back or not.
  **A clock set back while connected writes no gap and breaks nothing, so a change in the next event is still live, but no moment is kept.** When an event's, snapshot's or timed heartbeat's time is more than a second earlier than last heard (never a replay, which is ignored first),
  every moment kept for every resource of the service is forgotten, its values kept; nothing that report finds is dated; and last heard is saved at once.
  Reasons: `first`, `service-restarted`, `too-far-behind`, `unreadable-event`, `fault`, `disk`, `cannot-write`, `file-replaced`. `fault` is for an event skipped because the store cannot take it. `disk` (with `disk-low`)
  and `cannot-write` are for a service whose own write failed and which lost events by it, cleared by its next committed event or snapshot; for a stream that lost nothing itself but was **paused** for one of them
  (also when the trouble was met in a heartbeat), cleared by a committed event or snapshot of a later connection (what the paused one still hands over leaves it), or by a saved heartbeat of one, as long as nothing of it was lost; and, when the app could not write
  from its start, for each service not yet written. A service's own loss is named before a pause. A gap still open has no row, so every answer also says how far each service has been followed.
  The limits of a reason, and one of a gap:
  - The reasons live in memory, so after a restart of the history a disk gap reads `too-far-behind` or `service-restarted`.
  - After a skipped event a disk pause still reads `fault`, while the service's own next failed write reads `disk`.
  - A pause that lands before the store heard anything of a new connection can lose its reason, never the gap.
  - A service's clock set back while the history itself was restarted, with the snapshot still later than last heard, cannot be seen: the gap then reads as an ordinary one, and is too short.
  - After a replay, until the next `:ts` or event, a step back smaller than the replay's age is missed.
  - A step back of a minute or less with the snapshot still later than last heard is not seen.
- **After something was lost the store does not trust the stream**, whatever the follower does. After a refused write or an event that could not be read, was skipped, or came with no snapshot of its epoch (the file
  and the follower then disagree, which has a log line of its own, one for each service until something of it is stored again), `last_heard` stands still, heartbeats included, until the next committed event or snapshot. An unreadable or skipped event breaks
  the chain of every resource of the service, as whose it was cannot be known; a refused event does too, unless that same event comes again.
- **One absurd resource costs only itself**: a number, a name or a nesting beyond the read limits, or a number beyond a double's range (`1e400`), makes that resource unreadable and the rest of its snapshot is stored. A snapshot of more than 8 MB, or nested more than 100,000 deep (its own two levels included), is refused as
  unreadable, logged once. A snapshot that is not valid JSON (`NaN`, say) is refused whole, too.
- **A heartbeat read late** (a slow drain, a suspend) does not count as now: the store takes the service's time from it, or none.
- **A running ramp is thinned**: a state whose only change from the last **stored** one is `brightness`, `mirek` or `volume`, with the same `ramp.commandId` and the ramp not only `scheduled` in either (a scheduled one moves nothing, so never thins), is stored at most every 30 s per resource. Rooms and zones share
  lights and a zone reports no ramp, so a state whose only change is `brightness` or `mirek` is also thinned while any resource of the service has a ramp that is not only `scheduled`. A state that finds a change is never
  thinned. No state stays held back for long: any write for that service first stores what has been held for more than 30 s, and the held one is written when the ramp ends and before a pause or shutdown. `thinned` says
  how many were left out, and `skipped` carries the sum of what a stored row replaces. The position moves past a thinned event as past a stored one.
- **Views**: `command` (the outcome's columns, read from `event` with `json_extract`, so there is nothing to keep in step) and `what_happened`.
- **Order** is `ts`, then `id`. Within one service and epoch `seq` is the true order. Indexes on `(ts, id)`, `(service, resource, ts)`, the command's id and `gap(service, from_ts)`.
- **A day is a day at home**: `history.zone` (required), so two days a year have 23 or 25 hours.

**As built in 13b.1a** (ADR-0044). Added to the table above: `held` (the state a ramp's thinning is holding back, in
the file so a kill loses nothing), `schema_meta` (the oldest app that may write, and the probe's write), and in
`latest` the `epoch`, `silent` (the names the resource's last report did not say; null if it said nothing or the chain has broken since), `unsure` (for each member not said since, when its value last held, or
null if never known), `broke` (the same for everything else, after a break of the whole resource) and `ramping`. The `command`
view exists; `what_happened` needs the causes and comes with 13b.2. The gap reason `file-replaced` is not written yet:
nothing tells the store a restored copy apart until 13b.2 makes the copies.

**What the app needs of the store** (13b.1b, 28 Dec 2026): `heartbeat(service)` and `heartbeat(service, Instant)`,
`pausing(service, trouble)`, `skipped(service)` (the reason `fault`), the public `OutOfOrder`, and a free-space floor
given to `StoreSettings` (5 GB unless configured, never negative).

### Why it happened

`what_happened` lists commands, and the states whose `reported` changed (without `art`). **A cause is judged for each kind of change in a state, never for the state as a whole**, since one state can carry a new track and a step of a
volume ramp. The kinds: *source* (`favourite`, `item`, stream), *playing*, *track*, *volume* (with mute), *grouping*; *on*, *brightness*, *colour*, *scene*; *online*. A fixed table says which commands and ramps can change which kinds, with a test
that every command in the services' API documents is in it. Each kind of change has a `cause` and a **`causeBasis`**, the first of these that fits:

1. `unknown`: found by a snapshot, or in a gap.
2. `itself`: no one asked and no one needed to: a track that follows another from the same source, and *online*.
3. `running`: strong. A command, **one and only one**, that can change this kind on this resource and was at work when the change came: from `startedAt` to `finishedAt` plus 3 s, a ramp until it ends.
4. `near`: a guess. A command that can change this kind, **started** before the change and finished no more than 5 s before it (60 s for Hue lighting) or after it, on the same resource, on the service's home (`all-off`), on a room of the same Sonos
   group, or on any Hue group, as rooms and zones share lights. Two or more, here or in 3, are all listed; none is chosen.
5. `none`: **"not asked through home control"**: an app, a wall switch, a routine, a power cut, or a request the service refused.

**`pendingCommandId` and `ramp.commandId` say what is waiting or at work, not what caused a change**: the first can name a queued command while another runs, and the second stays on every report until the ramp ends. They only help to find the
command. Nothing is called exact, as someone can turn a knob while a command runs. Until a command's outcome arrives, its times and client are not known and the answer reads "not settled yet".

Only a command that can have had an effect counts: `succeeded`, `abandoned`, `cancelled`, or a `failed` one that had started. `merged` follows its survivor; a `noop` never counts. The service's own (`reload`) is shown as its own, and
one with no client id as "a client that did not say".

### The API

- `GET /v1/history?resource=&service=&client=&type=&name=&from=&to=&limit=&before=`: `what_happened`, newest first, at most 500, with the gaps inside, how far each service is followed, and `keptFrom`. `name` is a command's or an
  occurrence's. `from` and `to` need an offset, `before` is an opaque cursor. `raw=true` gives the stored events. No SQL over HTTP.
- `GET /v1/history/days?name=&resource=&from=&to=`: counts a day, **each with the minutes of gap in it**, so a day not listened to never reads as a day with none.
- `GET /v1/history/at?time=`: every resource's state at a moment, and whether that moment is in a gap or a thinned ramp.
- **For 13b.2:** a `clock-moved-back` gap has no `to`, and its `from` and `resumed_ts` may be in either order. Every answer must show it for any window near either of the two times.
- `GET /v1/history/status`: `ok`, `disk-low`, `cannot-write`, `bad-file`, `schema-newer` or `fault`; for each stream whether it is caught up and when last written; the last copy's time. No resource, name or path.

Answers carry `Cache-Control: no-store`. A problem names the bad parameter, never its value; an SQL error is logged by its class and code only. It is not put behind `tailscale serve`: admin-app is the way to see it.

### When something is wrong

- **Disk full, or under the free-space floor, 5 GB unless configured** (`disk-low`): the transaction rolls back, the streams pause and a small write is tried every 30 s; then they resume from the saved position. What the services no longer hold is a gap.
  Only the free-space floor and SQLite's "full" (13) are called this.
- **Cannot write for now** (`cannot-write`): the other errors that trying again can cure (SQLite's 3, 5, 6, 7, 8, 10, 14 and 15: busy, read-only, an I/O error, cannot open), and a folder that is missing or cannot be asked for its free space. Handled the same way, without blaming the disk's space.
- **Any other database error, or any other failure inside a write** (`fault`), such as the driver's native library not loading: tried again like the above, but not reported as either of them. A fault in a read does not stop the writer.
- **A corrupt file, or not ours** (`bad-file`): it stops, never retries, and never deletes or replaces the file. An existing file is first looked at read-only, so looking changes nothing, a left-over `-wal` included.
  A `-journal` left by a kill while the file was first made cannot be played back by a read-only look: then the file's own header decides. Ours, or one page at most without a mark, goes on to the writing open, which
  looks again before it changes anything; anything else is `bad-file`, both files untouched.
  A new file is created `0640`, and SQLite gives its `-wal` and `-shm` the same.
- **An older app on a newer schema** (`schema-newer`, after a roll-back): it leaves the file alone, reads no events and stays healthy.
- One log line when it starts, one an hour, one when it ends: when each write that failed has itself worked, not merely a probe or another stream's. Process health stays UP (ADR-0016).

**Schema changes** are numbered steps, each with its `PRAGMA user_version` in one transaction, run after the app is up with the streams paused, so a slow one can't roll a release back. They only add, and each records the oldest app that
can still write.

**Kept** 2 years (`history.keep-days: 730`), pruned nightly 1,000 rows at a time, never touching `latest`. Over `history.max-size` (1 GB) the oldest days go first, with one WARN and a later `keptFrom`. Size is pages **in use**, as
a SQLite file doesn't shrink when rows are deleted.

**Pruning by age or size keeps a baseline**: for each resource, the last state at or before the new `keptFrom` stays (`origin` and `ts` as they were), in the same transaction as the deletes, so `at` and the first change after `keptFrom` are
right for all of the kept time. The one it replaces goes. Gaps go once they end before `keptFrom`. `at` for an earlier moment is a 404 that says from when it is kept, and `what_happened` never lists a baseline as a change.

## 5. Running it (13b.3)

- **The native library is in the image.** The driver unpacks one to `/tmp` and loads it from there, and `/tmp` is `noexec` here and stays so. The Docker build takes it out of the driver's jar for the image's platform to `/opt/sqlite` (root,
  0555), and `org.sqlite.lib.path` names it. Native access is granted explicitly, so no warning breaks the JSON log. **A CI step runs the built image with compose's own restrictions** and writes and reads a row; nothing else would notice.
- **A bind folder, `/opt/home-control/history`**, the platform's first writable mount, made once by the owner: `sudo install -d -m 2750 -o 10001 -g <deploy-user> /opt/home-control/history`. The database is 0640, so the deploy user can read it and
  nobody else. `deploy.sh` stops before changing anything if it is missing or has another owner. `compose.test.sh` allows this one difference and checks that no other app has a writable mount. `history/` is ignored by git and Docker.
- `history` joins `port_for` in `deploy.sh`, `watch.sh` and `release.sh`, and the apps an older tag may lack. The image package is made public once.
- **Backup.** At 02:00 the app writes one copy: `VACUUM INTO` a new name in `history/copy/`, `quick_check`, renamed over the last, only if twice its size is free above the 5 GB. `backup.sh` treats it apart from the nightly archive, which it must
  not hold up: on Sundays it compresses the copy into that **month's** file and keeps 2 on the box, so the off-box side, which is never pruned, gains 12 a year. It is sent after the archives, with a time limit of its own.
- **Restore**: stop it, delete `history.db`, **`-wal` and `-shm`**, put the copy back, start it. Its position is old, so it writes a gap.
- **The watch gets a third check of its own** (`secrets/hc-ping-url-history`; no file means not set up): alive, `ok`, both device streams caught up, and a copy under 2 days old. It stays out of the services check, where it could hide a dead service.
  `TimeoutStartSec` becomes 120.
- **Plain SQL on the box**: `sqlite3 -readonly` on the live file while the app runs, or on last night's copy at any time. A reader without write permission to the folder can read only so: while the app runs, or the copy. `docs/HISTORY.md` has ready queries, and says to close the session after use.

## 6. The radio's cuts (13c)

New in sonos-service: the relay notes when a station's connection was cut, when its audio came back and whether a room heard it.

**A cut** starts when the connection of a station that has played ends (closed, reset, silent past its patience, or a change of codec) while someone listens. It is timed from the last audio before it, not from when it was noticed. It ends with the first **new** audio: a reconnect that brings only a replay does not end it. The last listener leaving does not end it, as a speaker that has run dry drops its connection and comes back; a station that stops first ends it with no `durationMs`. Not a cut: the first connect and its tries, learning with nobody listening, an unsuitable station, a quiet spell within the patience, shutdown.

**Leaving the relay package:** the station records a cut under its lock and offers it, once the lock is free, to a queue of 32 that the supervisor's tick empties. A full queue only counts what it cannot keep.

- An `occurrence` on `household/home`: `{"name":"radio-cut","cutId":"…","rooms":["lounge"],"hidden":true,"count":1,"startedAt":"…","durationMs":2140,"item":{…},"favourite":"…"}`. `startedAt` is when its first cut began; the event's `ts` is when it was sent, which can be over a minute later. `item` and `favourite` mean what they do in room state, are each optional and are read from it, never from the station's address.
- **At most one a minute for each station**, so a flapping line can't push other events out of the 1,000. The first is sent once the speakers have had 5 s after the audio returns; the cuts of the next minute become one, with `count`, the sum of their lengths and every room. A cut still open at the minute's end goes in the next. Each occurrence has one `cutId`, given when its first cut starts.
- **`hidden`** is `true` if no room heard any of the cuts, `false` if one did, and absent if that can't be told. A room heard a cut if it left playing with no command to explain it, if the service's own recovery moved it off the relay, or if audio was skipped because the new connection could not be matched. A group a command acted on, one that paused, one whose reports were lost or unknown and a speaker of no known room say nothing either way. Cuts that were dropped are counted in their own station's occurrence, never another's, and make its `hidden` and `durationMs` absent; an occurrence whose cuts were all dropped is still sent, so no `cutId` points at nothing. The once-a-minute limit goes by the station's identity in the relay directory, which a station object made again shares.
- `rooms` are all the rooms of every group that listened at any time during the cuts, joiners and leavers included.
- **`radio-stopped`** `{"name","room","cutId"}`: the room stopped (`STOPPED`, not paused) during a cut or within 30 s after one, with no command, pause or move of the service's before it. It does not say the cut was the cause: a stop made in the Sonos app looks the same.
- `household/home` also gains `radioCuts` (`count` since the service started, `lastAt`), as ADR-0008 asks for an occurrence that must not be missed. It changes only when a `radio-cut` is sent, and is absent until the first. So a gap still shows how many were missed.
- **The relay sees a cut only while a room plays through it**, so a room's state also gains `relayed`, and the answer is always cuts **and** hours: "3 cuts in 21 hours; 6 hours played directly, where cuts are not seen".

All of it is additive, with no address. The deck and admin-app don't change.

## 7. Later

- **The private stream logger** (owner, 2026-12-23). Its dated files lose nothing by waiting, and `docs/HISTORY.md` shows how to load them into a file of their own and `ATTACH` it, so one query covers both. An import is built only if that proves awkward.
- **Why liminal and CineLight asked.** What they asked is in the `command` events already. The reason needs one small change in each repo, or for CineLight Plex's second webhook address: planned with each once it is live.

## 8. The PRs

| PR | What | Needs |
|---|---|---|
| 13a.1 | The follower split from the deck's half, inside deck-adapter | 12.3d released |
| 13a.2 | The move to `platform-client`, and the gates | 13a.1 |
| 13b.0 | `BindCheck` shared | |
| 13b.1a | The module and its store alone: schema, positions, gaps, snapshots, thinning | nothing |
| 13b.1b | The app: following the streams into the store, pacts | 13a.2, 13b.0, 13b.1a |
| 13b.2 | Causes, the API, retention, limits, status, the nightly copy | 13b.1b |
| 13b.3 | Image, compose, scripts, backup, watch, SETUP. No Java | 13b.2, 12.3b.2 |
| 13c | The radio's cuts in sonos-service | 12.3a |
| 13d | A History page in admin-app: day, room and client (GET forms, as in 12.3e), the timeline with its gaps, cuts a day | 13b.2, 12.3e |

13a.1, 13b.1a, 13b.1b and 13c get two review lenses each. The history writes its own pacts for each service it follows, and 13d adds admin-app's with the history. 13b.1b's pacts include a state whose `reported` has `unknown`, as state event and in a snapshot. 13b.1a brings an ADR (SQLite, the schema and roll-back rule;
ADR-0044) and updates CLAUDE.md, PLAN and `AGENTS.md`; the first writable mount comes with 13b.3.

## 9. Tests that matter

- **the two questions at the top**, through the API: a light on at 03:00 by a client, by all-off, by a ramp, by an app, and during a gap; a week of cuts with a gap in it;
- killed between any two steps of a write: each event once and no silent loss; a handler that throws is given the same event again;
- a restart that resumes with no snapshot; a snapshot at exactly the saved `seq` (no gap); one after an unreadable event, with the same epoch (a gap); an event at or below the saved `seq`; two services with the same numbers;
- a service restart whose snapshot has only the home resource, then each room: nothing marked live, nothing removed, a room differing only in `art` not a change;
- a 30-minute ramp on a room and its zone, the history restarted in the middle and cut off for 20 minutes;
- the playlist moves on, playback is paused by hand, and the volume steps, all during a volume ramp, apart and in one state: only the volume is the ramp's;
- a `command` that arrives after the state it caused; one command running with another queued: the change is the running one's, whatever `pendingCommandId` says; two possible causes; none; `merged`, `noop` and `failed`;
- disk full, low, read-only and corrupt; paused past the liveness limit without a halt; pruned at the size cap and still writing; pruned by age and by size with a resource last changed before the cut, which then changes: `at` is right on both sides, and just after the cut; a year's end, a clock step back, both clock changes;
- a new app migrates, the old one starts, the new one returns; a restore from last night's copy with an old `-wal` beside it;
- a first read that fails and then works: unknown, then the value as found, never a cleared state; an idle room read as empty, its music live hours later; two restarts before a member is read;
- the chain broken by a gap, `unknown`, a missing or unreadable resource and an unreadable event, each also across a restart and a clock step back; every shape of rubbish as an event and in a snapshot; a refused and an unreadable event, then a heartbeat, a snapshot or the next event; an absurd resource and an oversized snapshot;
- the files as they stand at every boundary of the set-up, copied while a child process waits, and two real halts; a journal left by a kill, ours and another program's;
- no resource, name or value in a log line, a problem or the status.

## 10. For the owner

1. How long to keep it. **Decided by the owner, 2026-12-27: 2 years.**
2. Others live in the house, and it records which rooms were used and when, never who. **Decided by the owner,
   2026-12-27: everyone at home is happy with it.**
3. Before the release with 13b.3: make the folder, install `sqlite3`, and add the third healthchecks.io check.
