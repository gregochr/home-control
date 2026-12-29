# Step 11: radio that survives cut connections (the relay)

Owner request, 2026-12-22: find out why the radio pauses, fix it, and make it automatic: "if I add Classic FM Movies then
magic just needs to happen". The decision is recorded in [ADR-0037](adr/0037-radio-relay-in-sonos-service.md).
**Reviewed through two lenses (2026-12-22); the findings are folded in (section 10).**

## 1. What was measured (2026-12-21 and 22)

- Long-lived connections from the house are silently cut several times a day, at the router or on the provider's line.
  The connection stays open and no more data comes. New connections work at once. Unrelated stations are cut in the same
  half second.
- A speaker notices only when its buffer runs dry, about 19 s later, and is then silent for about 2 s while it reconnects.
  Once it stopped altogether.
- A prototype relay, outside this repo, hid 7 of 7 real cuts. The speaker kept one connection to it for over 5 hours.
- **The station replays its last 14 to 15 s to every new connection, byte for byte the same** (Classic FM and Classic FM
  Calm). So a new connection can be joined to the old one with nothing lost or repeated.
- **While a radio favourite plays, the speaker reports the station's real address** as its current track URI, such as
  `aac://https://host/path`, though the favourite itself is an opaque `x-sonosapi-stream:` id. `PlayerReport` already
  carries it (`currentTrackUri`).
- Song titles come in the stream as ICY metadata, only when asked for (`Icy-MetaData: 1`, then `icy-metaint: 8000`), as
  `StreamTitle='Artist - Title'`. It is empty during speech and adverts.

## 2. What it covers

Nobody lists stations. A source is relayed when it proves suitable, and otherwise plays exactly as today.

| Source | Relayed? |
|---|---|
| A radio favourite whose real address is one continuous MP3 or AAC stream (Global Player stations, most internet radio) | Yes, by itself, including favourites added later |
| `POST …/stream` | No. The service never fetches a caller's URL (`docs/API.md`), and liminal's streams never cross the router |
| Radio sent as many short files (HLS; perhaps BBC Sounds, probe P3) | No. A cut costs one short file, which the speaker can ask for again. 11b logs rebuffers, so we will know if it matters |
| Spotify, Apple Music and other on-demand tracks | No. Only the speaker may fetch them. It downloads ahead and can resume a file |

## 3. How it behaves

### 3.1 One internal command: reload
Everything that moves a playing room between the station and the relay is one new command, `reload`, to the relay or to the
station directly. It is queued on the coordinator's queue like any command and holds the usual locks.
- **Guard, checked under the coordinator lock right before sending:** a direct read says the coordinator and the favourite
  are as they were. A move **to** the relay also needs `PLAYING` and an unchanged command count: every transport, play,
  ramp and grouping command on any room of the group raises that count when the queue accepts it (under the queue's lock,
  after the last thing that can refuse it and before it can run; a command answered 404, 429 or 503, and a ramp posted
  again, raise nothing). If the guard fails, nothing is sent. What holds a recovery back is not the count but the gate
  (3.5).
- **Order:** the browse and the household read; for a move to the relay the shutdown gate, the hand-back copy and state's
  note of the address; then the direct read of what the speaker is doing, the last thing that may wait, so a stop or pause
  pressed in the Sonos app during an earlier wait is seen (no command counts it); then the checks, none of which waits
  (ramps included, read from the queues' published views through reads found for every room before the speaker was read,
  so no lock or monitor of the service is taken between that read and the send, and nothing is sent to the relay for a
  group with a member that has no room in the catalogue; and whether shutdown has begun since the gate let the move in);
  then the send.
- **Ramps:** a reload to the relay is not started while a ramp covers a room of the group; it is tried again when the ramp
  ends. A reload to the station never cancels a ramp: the ramp watch treats the two addresses as one media and ignores the
  `STOPPED` that the reload itself causes: the watch leaves a room's stops alone until it has seen it stop and then play
  again after the reload's calls, or for 10 s at most, counted from when those calls were made (with no limit while they
  are still being made). A reload that has begun to run holds the next one for its coordinator back until it ends; one
  only queued, for 30 s.
- It appears in `GET /v1/commands` and as a `command` event with client id `sonos-service`.
- At most 3 reloads per room in 15 minutes. After that the room stays on the station directly for an hour (3.5, Limits).

### 3.2 Learning a station
1. A favourite plays directly, as today, when its address is not known.
2. When the room reports `PLAYING`, the service reads the coordinator's media URI and track URI **in one direct read**.
   (Merging events could pair a new favourite with the previous one's address.) If the media URI is the favourite's and the
   track URI wraps an `http` or `https` URL, that URL is the candidate.
3. The relay opens it. It is suitable when it answers 200 (`ICY 200 OK` counts), its type is `audio/mpeg`, `audio/aac` or
   `audio/aacp`, it has no `Content-Length`, its audio parses as MP3 or ADTS frames, and after the opening burst it arrives
   at about real-time speed. A file sent without a length fails that last test.
4. The room is reloaded to the relay: one gap of about 1 to 2 s. The verdict takes about 11 s of one connection (a 3 s
   burst, then 8 s measured), so the first automatic reload comes roughly 11 to 15 s into the first play.

The address is kept in memory by favourite id, with the favourite's own URI; when that URI changes it is learned again. A
Global Player station is kept by its number instead (ADR-0037, amended 2026-12-27): a change of account or `flags` learns
nothing again and keeps the verdict and the quiet spell. After
a restart each station is learned again on its first play. An unsuitable station is not tried again for 24 hours.

A favourite started in the Sonos app is learned from but not reloaded (section 9). Whether a room is to be moved is decided
at each tick from what is true then: a coordinator that plays directly what this service played there, whose station can
be offered now, is moved, however and whenever the station became known (its own read, another room's, before or after its
play, or while it was paused). A move that loaded nothing (skipped, refused by the queue, or certainly never delivered) is
tried again with the back-off of 3.5. A room is not moved again to a station it was sent back from, could not connect to or
would not take: only a new play, or the station being learned again, ends that (starting a room again does not).

**Brakes** (2026-12-27). Every move that may have stopped the music counts towards the limit of 3.5, one that fell back or
left the room owed as well as one that was sent; starting the room again does not count. Nothing is decided or moved for a
group until 10 s after the last command accepted for any of its rooms, of any kind, volume and mute included, nor while
one of them still waits or runs. This only delays: volume and mute still cancel no move and no ramp.

**The cap.** Whatever the cause, one play is moved to the relay at most **twice, however long it lasts**, counting our moves
that may have interrupted it (sent, fell back, owed), not plays, resumes or ways back. After the second the room stays off
the relay until it is played again: time, a station learned again, another room or a resume lifts nothing. A way back to
the station is never refused by it. So one play has at most four gaps from the relay if it started directly (two out and
two back) and five if it started through the relay (its first way back). Reaching it is logged once, at info.
A ramp that is queued or resolving holds a move back as a running one does. The direct read, the wait for the
verdict and the wait for audio before a move run off the tick's thread, at most one of them for a coordinator at a time.

### 3.3 Playing a known station
The favourites are browsed on every play, as today, so a removed favourite still fails with `unknown-resource`. Before the
play takes any lock, the relay opens the station. **Only if valid audio arrives within 2 s is the speaker given the relay
address.** Otherwise the favourite plays directly, so an old address can never cause silence.

### 3.4 Relaying
- One upstream connection per station, however many rooms listen. It is open only while someone listens, plus 60 s.
- A ring buffer of the last 60 s, at most 4 MB per station, at most 4 stations. A fifth plays directly.
- **A cut** is no data for `max(2.5 s, 3 × the longest normal gap seen)`, capped at 8 s, or a closed connection. The relay
  reconnects at once, then after 0.5, 1, 2 and 4 s.
- **Joining:** the last 8 KB in the ring is looked for in the new connection's replay. If it matches in more than one place
  (digital silence), the compared tail is extended backwards until the match is unique.
- **No match** (an advert break served differently, or an outage longer than the replay): continue at the first whole frame
  nearest the expected position by elapsed time. This may be a small audible skip, never a stop.
- A new listener starts about 15 s behind the newest audio, on a whole frame, so the speaker fills its buffer at once.
- ICY metadata is taken out before audio reaches the ring (it would break the join) and kept with its audio position. It is
  put back per listener at that listener's own interval, so the speaker shows the song. Only `StreamTitle` is passed on,
  cleaned and cut to 200 characters.

### 3.5 Never worse than today
Each of these ends with a guarded reload to the station, which also fetches a fresh address:
- **No good audio for 10 s**, whatever the reason: refused, any error status, DNS, a changed type. The speaker still has
  buffer left. The station is then left alone for 5 minutes, doubling to 24 hours (counted for each Global Player
  station, else for each version of the favourite). The wait before an address is read again, after a read that failed,
  is the room's own: another room of the station reads for itself. One read of a station runs at a time.
- **3 failed joins in 10 minutes:** the station is judged unsuitable.
- **The speaker never reached the relay:** checked 5 s after a play or reload, with no lock held, for a connection from any
  speaker of the coordinator's group, a bonded one included, to the station it was given or one since made for that
  address. After 3 such misses with no speaker ever having connected (a missing firewall rule), the relay
  is `unreachable`: one warning is logged, and it is tried again after an hour. The check stays until the speaker connects,
  the room is found to hold something else, or the reload to the station has been sent; a failed reload, or a command to the
  group, does not drop it. Whether that reload may also start a stopped room is the gate's to say (below).
- **Connected and not playing:** a speaker may connect and still play nothing. The check then lasts until the room has
  reported `PLAYING` or `PAUSED`. The load's stamp is taken just before it is sent, so a `PLAYING` report made while the
  call is still out (or one read after it failed) counts as heard; a report from before does not. A room that reads
  `STOPPED`, or has not reported `PLAYING` within 10 s, is given its station's own address, and played if the gate
  allows. **But after a move of music that had been seen playing, a speaker that did connect and is then said (by a report
  or a read) to be `STOPPED` or `PAUSED` was stopped by a person:** it is given its station's own address without playing,
  and the silence is written down. One still `TRANSITIONING`, or not answering, is given it with `Play` as above. The
  station is not blamed. A speaker that a direct read finds `PLAYING` is not sent anything by the check; whether the load
  it was sent is paid for is the debt's to judge (below).
- **When a stopped room may be started (owner decision, 28 Dec 2026).** A silent speaker gets its music back, within two
  limits.
- **One record of intents per room** (28 Dec 2026). An intent is **silence** or **music**, with the moment of the press,
  or of the report for a stop or a start made in the Sonos app. Intents are compared only with each other, by that order,
  and **the last one decides**: after silence nothing starts the room (but for the 30 s below), after music the rest of
  this section applies. Recovery loads, moves and retries are no intents, and nothing is compared with the time of a load
  or an expiry.
  - A press is written down when the command arrives, before anything can refuse it, for the rooms of the group as it is
    then: offline (503), a full queue (429), the queue's own offline check, expiry, a drop and a failure on the wire all
    leave it (the first intent of a room as much as any later one). A room that joins a group takes over the group's
    record; one that leaves keeps it. A command for a room that has vanished, answered 404, is written down all the same
    where the service knows which player the key stood for. When the command runs, what was really sent replaces it, at the same press moment.
  - Silence: a pause, a stop seen made in the Sonos app, the final pause of a fade with `thenOff` (written when it is
    sent). Music: play, next, previous, any play of a favourite, item or stream, and a start seen in the Sonos app.
  - **Play-or-pause** is what was shown: what a command still waiting asks, else what the speaker last reported.
    `PLAYING` or `TRANSITIONING` means pause (silence), anything else means play (music). If it runs and sends the other
    one, that counts.
  - **A silent room that plays on** (a pause not carried out) is not moved to the relay, with or without a `Play`, until
    music is wanted again: asked when the move is decided and again as it is sent.
  - A command that loaded something new has that load's own recovery; one that loaded nothing leaves the old recovery
    running, counted from the press: the room is given **10 s** to bring the music first.

  | The last intent | How its command ended | The room |
  |---|---|---|
  | pause; play-or-pause shown playing | ran, 503, 429, expired or failed | stays silent |
  | play, next, previous; play-or-pause shown stopped | ran, 503, 429, expired or failed | may be given its music |
  | a play of a favourite, item or stream | accepted or refused | may be given its music |
  | the final pause of a fade with `thenOff` | sent | stays silent |
  | stop seen in the app | (a report) | stays silent, but for the 30 s below |
  | start seen in the app (below) | (a report) | may be given its music |

  `RelayIntentTableTest` walks every pair of intents and ways of ending against this table.
  "May be given its music" means: if it is owed any. The last press decides, accepted or refused, a play as much as a
  pause:
  - A silence that **reached** the speaker (it ran, or was seen in the app) ends the debt. One that did not (503, 429,
    expired, dropped, failed before the send) only suspends it: nothing is collected while silence is the last intent,
    and nothing about its age or tries changes.
  - A later music press, accepted or refused, makes music the last intent, so the suspended debt may be collected,
    within its own 10 minutes from when it was made.
  - A suspended debt goes for good once the speaker is back and has given its first word with silence still the last
    intent, or after its 10 minutes.
  - What comes back is always what the debt was for, what the room was playing, whichever button was refused: a refused
    favourite is told as failed and is not loaded later.
  - A refused play makes no debt of its own: a room that was quiet when it went out of reach stays quiet.
- **A stop in the Sonos app** is a change into `STOPPED` from `PLAYING` or `TRANSITIONING`, reported or read by the
  room's coordinator (a member's is the grouping's), that our own load did not cause. `STOPPED` after a state nobody
  knows and `STOPPED` repeated are no change.
- **What ends a silence without a press.**
  - After a stop seen in the app: any later `PLAYING` report of the room's coordinator, whatever started it. It is also
    how a coordinator that leaves its group, and stops before the new grouping is seen, silences no room that plays on.
  - After a pause or a fade's pause of ours: only a change into `PLAYING` from `STOPPED` or `PAUSED` (`TRANSITIONING` is
    no state of its own, and what was known survives a spell out of reach). Not while a play or pause of the group has
    still to run; not when an earlier play of ours, its music not yet seen, explains it (no longer, once the speaker has
    said after our pause went out that it stopped or paused); and, after our pause went out,
    not from a speaker that was opening or playing then and has not since said it stopped or paused.
  - Music asked for counts as seen only once that command's own call has gone out.
- **A speaker that never got our stream** (28 Dec 2026). While a move's connection check is open and no speaker has
  connected to the station since the move, a `STOPPED` is our failed move, no one's stop (the check is open from before
  the load is sent, and a stop heard late, before it is closed, counts too): the station is given back and
  played, through the gate (a pause still wins). A speaker the relay turned away did not get the stream either. Once a
  listener has connected since the move, or any listener that cannot be told to be another's (a shared station, a pair's
  other speaker), or the check has closed, a `STOPPED` is someone's. One give-back per move; the 10 minutes bound it.
- **A load without a `Play`** (a room not playing is given its address and left so) stops nothing that was playing, so no
  later `STOPPED` of it is judged as anyone's stop of that load.
- **Our own load's `STOPPED`:**
  - between `SetAVTransportURI` and the answer to our `Play` it is ours, unless `TRANSITIONING` or `PLAYING` of the load
    has been seen;
  - after that it is someone's;
  - if none was seen during the load and nothing has been seen moving since, the first `STOPPED` may be ours arriving
    late: the speaker is read once, away from the tick and holding no lock. Found `PLAYING` or `TRANSITIONING`, the
    report was the late one; found `STOPPED`, or not read, it is someone's stop of when it was reported;
  - a load that failed or had no answer, whose address arrives later: the first `STOPPED` showing that address is ours.
- **The owner's limits** (decisions of 28 Dec 2026, not to be raised again):
  - **Quick stop, 30 s.** A stop in the Sonos app may be undone only if it came within 30 s of a play pressed here
    whose music has not been seen playing, and **once** per play, whichever room the music has moved to since. Once the
    music has been seen playing, a stop is never undone; so a room we move, which was playing, is never started after a
    person's stop.
  - **Silent speaker, 10 minutes.** Music still owed because our own move or way back failed is owed for 10 minutes from
    when the debt was made. An heir, a ramp or a refused try never starts that afresh.
  - **Unreachable speaker** ("Gets music back"). A speaker the service could not reach, back `STOPPED`, is given the music
    it is owed, within the 10 minutes, even though someone might have stopped it in the Sonos app meanwhile, unseen by us.
  - Once `PLAYING` or `PAUSED` has been seen of a load (reported, or read directly), a load not yet heard is over.
  - A pause or stop through this API is **never** undone, at any stage of a recovery, also when the speaker was
    unreachable at the press: a pause refused for that, or dropped, expired or failed before it was sent, is silence all
    the same, unless music was asked of the room after the press.
- **What a report of the replaced address says.** Until a report shows another address, one that still shows the address a
  load replaces is of what was there before: its `PLAYING` or `PAUSED` is not the load seen. A `STOPPED` in it is judged as
  above.
- **A speaker turned away** because four other stations held all the places (a room that was paused): the room is given its
  station, and played only if it is still heard.
- **A room is judged by the station its own speakers are connected to now**, any of its group's, bonded ones included (in
  a stereo pair the other speaker may be the one fetching). A connection from an address of no known speaker counts as
  possibly the room's. The station last seen on or given is judged only while one of them is on it; else the one served,
  by the rules above, so a short absence is no failure. A room on none, whose address is served no more, is given its own
  copy. That another room still hears a station says nothing of this one. What is found wrong with a station is noted only
  while it is still the favourite's.
- **A quiet room** (`PAUSED` or `STOPPED`, which is also how a radio pause in the Sonos app reads) on a station that can
  no longer be served (its version replaced, or unsuitable), or that is stale with nobody listening, is given the
  favourite's own address without playing. Not while a connection check or a debt is open for it, asked again just before
  sending: either would then find the address gone and give the room up.
- **One debt per room: music a load of ours should have brought** (29 Dec 2026).
  - **Armed** in one place, at the send and before the call, for every load that should play: a play, a move, the way
    back, a reload, and a play of a relay address that nothing serves. Whatever becomes of the answer, the listener or the
    speaker, it stands (but see "never reached the speaker" below). A volume, mute or grouping command, or a fade that has
    not ended, says nothing of it, and none of them stops a recovery's reload under way (only a move to the relay gives
    way to any command for the room's group).
  - **Paid** only by evidence that audio reaches that load. On the relay's address: the room `PLAYING` it, and a
    listener that may be the room's, connected since the load and sent audio since. On the station's own address the
    speaker's word that it plays is all there is, and is believed; such a debt neither stops nor delays the move to the
    relay, which arms its own. Something else playing or paused says nothing of the load. The position
    (`GetPositionInfo`) is not used.
  - **Ended without payment** by silence asked here or seen in the app (but for the 30 s below), by the room being seen
    paused on that load, by 10 minutes, or by the tries below.
  - **Collected** in one place, the tick, and never blind: the speaker is read under the coordinator's lock right before
    the load would go. `STOPPED` on what was set is loaded and played, as the gate allows; so is one still
    `TRANSITIONING`, and one on the relay that says it plays and has no listener, once the load has had its time. No
    answer keeps the debt and counts no try. A room with sound coming out is never loaded again.
  - **Tries and waits.** At most 5 tries, one counted only when a load really goes out, then one warning. Each load is
    given longer than the one before to be heard, counted from its send: 10, 20, 40, 80, 160, and 200 s after the last,
    since every load restarts a station that is still opening. A station that needs 25 s is loaded twice more at most. A
    load found to have left the room without its music waits only for the ordinary back-off. A favourite **play** that
    fails through the relay is played directly once, in the same command, and counts as a miss towards `unreachable`.
- **A load that certainly never reached the speaker** (the connection was never made, or the speaker refused the address;
  a timeout or a reset after sending is not certain) has changed nothing there:
  1. what was owed before stands as it was, with its age and tries, and no try is counted. A pause that arrived while the
     send was out wins: nothing is put back;
  2. a person's play that failed so makes no debt of its own: the command is told as failed;
  3. a load of our own to bring music back (the way back from a failed station, a reload of a room cut off, a debt's
     try) leaves the debt standing, made if there was none and aged from the first such send; it is asked again on the
     back-off, for up to the 10 minutes;
  4. a move of a room playing on its station's own address leaves nothing owed: it plays on, and the move is tried
     again as usual.
- **The gate.** Whether a recovery may load and start a room is answered in one place, by the reload itself, with the
  coordinator's lock held and after every wait, right before the load is sent, and again before a second `Play`. Every
  recovery goes through it: the way back, a send back, a debt, a room that takes a debt over, the hand-back of a room
  left by an earlier run, and shutdown's start of a room left stopped. Earlier checks only save work.
  - **Refused** if the last intent is silence (but for the 30 s above); if a load not yet heard has been seen playing
    or paused; or if a debt is more than 10 minutes old. A move's second `Play` and shutdown's hand-back of a playing room
    ask the same, and load without playing after silence.
  - **Wait.** While a play or pause is accepted but has not run, in the queue of any room of the group, while a stop is
    still to be read, or music was asked
    under 10 s ago with nothing loaded since, the recovery sends nothing and ends that try: it holds no lock and no place
    in a queue, queues no command, counts neither as a failed try nor against the 3 reloads in 15 minutes, and asks
    everything again later. Once the command has run, been refused, merged, dropped or expired, the gate answers. The
    10 minutes and the 30 s still run.
  - A recovery that may no longer start a room, where its address must be replaced all the same, loads it and does not
    play it. After silence it never plays, whatever the speaker reads, and a load that does not play makes no debt.
- **What cannot be told apart** (a list to keep honest):
  - a speaker that gives up by itself and a person's stop: nothing received marks an error (`LastChange` carries only the
    transport state). So one that connected to the relay and then gave up, or stalled and reports `STOPPED` by itself
    after music that had been seen, stays silent;
  - a person who presses stop in the app before the speaker has connected after a move gets the music back once;
  - an unreachable speaker stopped in the app meanwhile: it is given its music within the 10 minutes (owner);
  - a stop made in the app while our load is under way, before the load is seen to start: taken for ours;
  - our own stop arriving after a report of the address it replaced: taken for a person's;
  - the address a failed load replaced, chosen again in the app, reads as the old one and is not "seen";
  - stops made before a restart of the service are unknown;
  - a hand-back that failed, or a crash, can leave a room quiet until play is pressed: a new run that first hears
    `STOPPED` or `PAUSED` from a room on the relay's address gives it the station's own address without Play (first
    heard `PLAYING` or `TRANSITIONING`: with Play);
  - a speaker that connects to the relay, says `PLAYING` and never reads looks fine until the relay's write blocks and
    the listener is dropped. From then on it is the usual "nobody connected": a debt still open is collected. A debt
    already paid (the first writes went into the socket's buffers) is not opened again, so the room is left to what the
    speaker does next; a `STOPPED` of it is then read as a person's, and it stays silent;
  - a start made in the app while the speaker is unreachable is not known to the service;
  - a speaker that connects and gives up before any `PLAYING` of that load is heard: given its station or left
    stopped;
  - a stop in the app before any listener has connected after a move is taken for our failed move;
  - an unreachable speaker that gives up or is stopped: not told apart from our own failure;
  - a start in the app that crosses a pause pressed here, when no `STOPPED` or `PAUSED` is reported or read between the
    pause going out and that `PLAYING`: the pause stands (with one seen, the `PLAYING` ends the silence);
  - a start in the app whose report is lost or late when the service restarts or a station fails, with nothing read or
    told since the start showing `PLAYING`: it is treated as not made (a read on that path that finds `PLAYING` after a
    known stop counts; no extra read is made for it);
  - a stop in the app just after a crash, before left-over recovery has reached the room: the new run knows nothing of
    it, and a silent speaker on a dead relay gets its music back;
  - a room stopped and started again in the app while unreachable, both unseen: a pause pressed here stands;
  - a stop still being read when the service shuts down is never judged, and a room owed its music stays silent.
- **A debt ends 10 minutes after it was made** (above), so a room that was offline for hours never starts by itself. A
  try may keep a debt, but never makes one afresh after it expired or was paid.
- **After a group change** (or once the address is seen to have left the room, or a direct read finds it gone) reports are
  waited for **10 s** before a debt is given up, so that they count in whatever order they come. The room's own retry
  finding something else in those 10 s does not end it. When the owner no longer holds the address or no longer leads a
  group, the heir is looked for first: a player that was in the group, leads one, holds the address, is `STOPPED` and has
  been told nothing is then owed in its place, for what is left of the 10 minutes. An owner that joined another group and
  did not come back within the 10 s is owed nothing. A room that only vanished from the groups (unplugged, out of reach)
  keeps its debt until it is 10 minutes old, unless another room took the group over.
- **A check whose room stops leading, or loses the address with a group change, before `PLAYING` was seen** becomes such a
  debt, and goes the same way. At shutdown, an open check on a `STOPPED` room is treated as a
  debt: its station is loaded, and played if the gate allows.
- **Shutdown:** before the queues stop, a room still owed its music (below) is queued to be started, and every room playing
  the relay is queued for a reload to the station (both for a room that is owed and on the relay: the `Play` that seemed
  to fail may have worked). So is every room this run has sent a relay address to: a play or a move notes the coordinator
  and the favourite before its first call, inside the gate, and the note outlives the send, so a send that lasts longer
  than shutdown waits for it, or fails after setting the address, is still looked for. The reload waits for the
  coordinator's lock, so it reads the speaker after a send under way, whichever room's queue that command is on; a room
  that holds no relay address is sent nothing. No command count stops the hand-back; the direct read under the lock
  does. The queues' own 8 s drain runs them and the relay is closed after it, so hand-backs finish by about 10 s of the
  20 s grace period. Shutdown first waits, at most 2 s, for relay addresses already being sent; it does not wait for a
  tick. A play or move that had not yet passed the gate goes direct or is dropped.
- **A press still to run at shutdown** does not stop the owed room being queued: the reload asks the gate again when it
  runs, behind that press. If the press is still to run then, or under 10 s old, the room is left silent: there is no
  later try.
- **What the hand-back cannot reach** is left to start-up recovery (below): a command still running when the drain ends;
  a speaker that acts on a call that timed out after the hand-back has read it; a room regrouped during the drain, so
  that another room takes over the stream; and a hand-back whose own reads fail, or whose room's queue is full.
- **Start-up after a crash:** once favourites are loaded, any room holding a relay address, in any transport state, is given
  the favourite instead. It plays only if the first report said `PLAYING` and the gate allows: no silence asked of the room
  since start-up with no music after it (a ramp, grouping or volume command does not count); else a room found `STOPPED`
  stays stopped but works when play is next pressed. The room stops being
  "left over" as soon as this service plays there.
- The two above also run with `sonos.relay.enabled: false`. **Rolling back to a release without the relay** therefore needs
  nothing by hand after a clean stop.
- The relay port cannot be bound: the service starts anyway, with the relay `off`.

**The favourite's copy.** When the relay takes a room, the favourite's own address and metadata are kept in memory and used
for the reload back, the hand-back and state, so a favourite deleted or edited while playing still falls back and keeps its
media key. A copy is kept **for each version** of the favourite, a version being its own URI (3.6): a room's fallback, owed
retry, recovery, hand-back and state use the version in the address that room holds or was sent, so another room moved
with the edited favourite, or a move of it that is then refused, changes nothing for this one. The eight versions taken
last are kept per favourite: dropping one only once no room holds, was sent, is owed or awaits it would have to be agreed
with every move in progress, and eight edits while one room holds the oldest are not to be expected (that room would then
be given the favourite as listed). A play notes the copy and state's mapping as a reload does: inside the gate and
before anything is sent or finally checked, so a load that timed out and yet took effect has them. A version nothing is kept of (an earlier run) is given the favourite as listed. After a crash the copy is gone: a room whose favourite is no longer listed is **cleared** (an empty address,
nothing played).

**A load is two calls.** `SetAVTransportURI` stops the room and `Play` starts it, and either can fail or time out after
working. So after a failure the room is read. If it holds the new address and is not playing, `Play` is sent once more; for a
move to the relay that still fails, the station is loaded in the same hold.

The load and its first `Play` are one unit, with no check between them: a command accepted meanwhile waits for the
coordinator's lock, so it runs after both and wins, and skipping that `Play` would leave a waiting play-or-pause to find
the room `STOPPED` and start it. Every further send (the second `Play`, the station) is made only if, looked at after the
read and right before the send, the player still leads its group, for a move no room of it has been commanded since, and
the gate allows; if not, nothing more is sent, and the room is left owed for the gate to decide. During a shutdown the relay address is not played a second time, but the station
is still loaded. What is owed afterwards is the debt's (above): it was armed before the first of the two calls.

**Limits.** A reload that fails or is skipped is tried again after 5, 10, 20, 40 and then every 60 s for that room, until one
succeeds or a new command is accepted. A skipped reload whose favourite is missing from the browse asks for a favourites
refresh. A room is moved to the relay only while a reload back would still fit the limit of 3 in 15 minutes; a reload to the
station is never refused by the limit. A station that gives a play or a move no audio within 2 s is never forgotten for it,
since another room, or another press in the same room, may be about to be given its address. It is **stale**: no longer
offered until it has been learned again, and still served, the rooms on it left to the 10 s rule. Two that wait on it at
once count one failure. One that fails again at the same address within a day rests, as after silence. A room left over
from an earlier run is given 5 tries (and 5 more at music such a try left owed); after that it is left as it is until it is
loaded with something else. A reload back to the station does not need the browse when the favourite's copy is kept.

### 3.6 State
- **The relay URI** is `x-rincon-mp3radio://<advertised ip>:8791/radio/<favourite id>-<version>`, for AAC as well as MP3
  (the prototype has played AAC this way all along). So `source` stays `radio`. The version is 16 hex characters of a
  SHA-256 over the favourite's own URI: a hash and not a counter, so an address from an earlier run never matches another
  version by accident. A station learned again for the same URI keeps the version.
- State maps it back to the favourite's own URI before working out `favourite` and the media key, so deck buttons light as
  before.
- The metadata sent with it carries the favourite's title and art. `DidlWriter` cannot write art today; that is new.
- The song shows as `track`, through the existing radio parsing.
- No relay or station address appears in state, events or logs.
- `household/home` gains `reported.relay`: `on`, `off` or `unreachable`. It is always present.

### 3.7 Rooms that stop by themselves
Not resumed. The known cause is a cut, and those are now hidden. A restart for a stereo pair that re-forms is planned but on
hold (section 11, ADR-0038). The relay holds the speaker's connection, so it can
often tell a drop from someone pressing stop, but not always (a speaker that is switched off looks the same), and a wrong
guess restarts music someone stopped. 11b logs, for each stop of a relayed room, how the connection ended. If rooms still
stop by themselves, that log decides how to build the resume.

## 4. Security
- The address comes from a speaker, so ADR-0032's address rules apply: public addresses only, every resolved address
  checked, never on-link or our own, and the connection pinned to the checked one. IP-literal hosts are refused.
- Plain `http` is allowed, because the speaker would have used it. Ports 80, 443 and 1024 to 65535.
- At most one redirect, checked again from scratch, and never from `https` to `http`.
- The address may carry a token, so it is a secret: never logged, never in a `toString`, state or problem.
- The relay port answers only `GET` and `HEAD` for `/radio/<favourite id>-<version>`, only for learned stations of that
  version, and only to known speakers' addresses (rooms' players and those bonded to them: a stereo pair's other speaker,
  a sub or surrounds). A Global Player address goes on being served by the station its number names, whatever the
  favourite has become. Any other address of a version since replaced is refused like a station that can
  no longer be served, once the favourite's new address is learned: connections already open stay on their station, and a room that must connect again is given its own
  copy of the favourite. At most 32 connections; a request head of at most 8 KB within 5 s.
- A speaker that comes back may connect before any topology names it again: it takes over a relayed stream itself. So an
  address is known if it has been a speaker's in any topology of this run, not only the current one; at most 64 are
  remembered, the one seen longest ago forgotten first and never one of the current topology. A speaker given a new
  address by the router is known once a topology names it. An address never seen is waited for, up to 2 s, on its own
  thread, at most 4 at once and counted against the 32, while the household is read again. A connection turned away is
  warned of, without its address, at most once a minute. Which speakers make up a room is still judged by the current
  topology.
- Not JDK `HttpServer`: it sends an endless body chunked and has no write timeout. A small socket server on virtual threads
  sends `Connection: close` with no length, and closes a listener whose write is stuck for 30 s.

## 5. Where the code goes
A new Spring-free package `relay` in `sonos-service`, which knows nothing of rooms, UPnP or favourites:

| Class | Job |
|---|---|
| `Station` | the ring, positions, listeners, and the only thread that owns the upstream |
| `Upstream` (port) | opens an address, gives the answer's head, its raw bytes and its metadata interval |
| `JoinFinder`, `FrameScanner`, `IcyReader`, `IcyWriter` | pure functions |
| `RelayServer` | the socket server |

- **The `relay` package strips ICY**, not the client: the client returns the raw bytes and the interval. The client
  speaks HTTP/1.0 and refuses a chunked or otherwise coded answer.
- **The upstream client is new**, in `upnp`: the art client is TLS-only, buffers whole images and runs under one deadline.
  Only `OutsideLookups`, `PublicAddresses`, `LocalAddresses` and `OutsideHost` are shared. It gets its own lookup pool, so
  art can never delay a reconnect.
- `RelayDirectory` (in `room`) maps a station (a Global Player number, else a favourite id) to its address and verdict,
  and keeps the copies by id and version. `ReloadSpec` and its runner are in `command`.
- Config, both optional: `sonos.relay.enabled` (default true), `sonos.relay.port` (default 8791).
- **Also changes:** `SonosLayersArchitectureTest` (the new layer), ADR-0014 and ADR-0032 (notes), `AGENTS.md`, PLAN 3.5, 4
  and 5.5, `openapi.json` and `docs/API.md` (`reported.relay`, the `reload` command, ramps), SETUP section 5 (firewall),
  `config.example.yaml`.

## 6. Probes, run as hardware checks after 11b is deployed
They are not run before 11b: neither 11a nor 11b waits for them. After 11b is deployed, on the office pair, by the planning
session. They are audible, so the owner is asked first.

| | Question |
|---|---|
| P1 | Does the speaker show the title, art and ICY song when they come from the relay? |
| P2 | How long is the reload gap, and how long does the speaker play on after the relay dies? |
| P3 | What address do BBC Sounds and talkSPORT favourites reveal? |
| P4 | Does a group of two rooms still make one connection? |
| P5 | Does the speaker accept an empty address, which clears a room left on the relay by a favourite since deleted? |

## 7. Pull requests
| PR | Contents |
|---|---|
| 11a | The `relay` package and the upstream client, with their tests. Nothing uses them yet |
| 11b | Learning, `reload`, playing through the relay, state, fallbacks, shutdown and start-up, config and docs, and log lines for rebuffers and for how a relayed room's connection ended. Also: turn the relay off with one warning when certificate fetching is on (ADR-0032), and set `networkaddress.cache.negative.ttl` to 1 at start-up, with a test, because the JDK's 10 s cache of a failed lookup would outlast the 10 s fallback |

Both are foundational: two review lenses each before the PR opens. The prototype is stopped just before 11b is deployed,
since it uses the same port.

**Separate fix, not part of this step:** `/stream` refuses an `https` URL with 409 `unplayable`, though `docs/API.md`
promises it works (seen 2026-12-22). Find the form the speaker accepts, or correct the document.

## 8. Tests that matter
- **Join:** the output across a cut equals the uncut stream byte for byte, for cuts at every offset of a frame, in AAC and
  MP3, with ICY on and off, and with silent frames either side (longer than the tail, too).
- No match continues on a whole frame. A tail that spans the ring's edge still matches.
- A new connection that goes silent at once (seen at 22:03 on 2026-12-22); a listener joining in the middle of a cut; the
  last listener leaving as another joins (one upstream thread, always).
- **Guard:** a pause, a play, a regroup or a ramp from any room of the group between learning and the reload means nothing
  is sent.
- **Ramps:** one running through a reload to the station still finishes.
- Every case in 3.5 ends with the favourite playing directly, and no lock is held during any wait.
- A favourite started straight after another never learns the other's address.
- No address reaches a log, state or problem, with a tokenised address.
- Fake clock and scripted upstreams, no sleeps.

## 9. Owner decisions (2026-12-22)
1. A station started **in the Sonos app** is not moved to the relay for now: the app would show it as a plain stream instead
   of the favourite. It is still learned from.
2. This step comes before liminal (9g).
3. Rooms that stop by themselves are not resumed yet (3.7). A plan for one cause is on hold: section 11.

## 10. What the review changed
- One guarded `reload` command replaces four separate ways of switching. The first draft had no way to know that nothing had
  been commanded since, and its switches cancelled ramps.
- Waits moved outside the locks. The first draft would have blocked volume and pause presses for 5 s.
- The relay address is used only once audio is flowing, and a clean stop hands every room back first.
- Learning uses one direct read, and state maps the relay address back to the favourite.
- Cut: relaying `/stream` URLs. Deferred: resuming stopped rooms.

## 11. Music that stops because a speaker rejoins its pair (11c)
Owner request, 2026-12-24, after it happened: "Yes, build it". **On hold the same day, by the owner,** after the speaker test in
11.7: the speakers recover by themselves, and the stop was probably the relay turning the returning speaker away. That is fixed
separately. This is finished only if the music stops this way again. What was built is on the branch `feat/rejoin-restart`.

### 11.1 What was seen
The office is a stereo pair of Roams. Its first speaker (the one the household shows; "the primary") had been unreachable
since 03:30. At 09:48 the favourite played, through the relay, on the other speaker alone. At 09:49:28 the primary came back,
the pair re-formed, and in the same second the room reported `STOPPED`, its connection to the relay `CLIENT_CLOSED`. No command
had been sent. A second press of the button played it on the pair.

For radio a pause in the Sonos app also reads `STOPPED`, and the connection closes the same way. So the stop itself proves
nothing. **Only the pair re-forming does.**

P was a visible room leading its own group until the primary returned: the parser drops a group with no visible player, so
in any other shape the 09:48 play could not have worked. In other shapes nothing below fires, which is safe.

**Why it will happen again.** The primary is powered from a monitor's USB port. With the monitor off it goes to sleep or runs flat
when idle, and it comes back when the monitor is turned on. There is no other socket for it, so the service has to cope.
So the pair also loses its primary **while playing**: the other speaker may then carry on alone, holding the relay address
it was never sent a command for, and the primary returns minutes or hours later.

**A speaker that is not the room says nothing reliable.** With the pair paused, the invisible speaker still reads `PLAYING` with
the last address. When the primary vanishes, it can report that `PLAYING` as the room for a moment, and then `STOPPED`.

### 11.2 The rule
P is the player that was the room, C the one that is the room now. The music is started again when **all** of these hold.
Otherwise the room is left as it is, and one log line says which condition failed.
1. **The pair re-formed around P.** In the last topology that listed P as a room, it led its own group and no other room was in
   it. In a later one P is an invisible member (not a satellite) of a group led by C, which was not a room before, has the room
   key P had, and shares its group with no other room. The first topology since start-up proves nothing.
2. **P was playing on the relay**, a favourite this run of the service played on P or on C (P may have taken over from C
   during the music, so its own record may be empty), and P's own connection to the relay ended within 10 s of
   that topology, before or after, with `CLIENT_CLOSED` or `WRITE_STUCK`. The time is the relay's own (`Ending.tick`), never
   that of a report, because reports can arrive late together. P is matched by the address it had. P's `STOPPED` is not
   waited for: once P is no room its subscription goes, and the report may never come.
3. **Nobody asked for anything.** The last counted command for P or C is the play of this favourite (`CommandCounts` keeps
   both). It is a new check over the two players: the existing one compares group members and fails once P is in no group.
4. **No ramp** covered the room at the stop or in the minute before: `rampCovers` is sampled on each tick while P plays, and
   the time kept, because an ended ramp leaves no trace. A sleeper is never woken, and a wake's client retries by itself.
5. **P was not muted**, and its mute and volume are known from its last rendering report.
6. C's group, coordinator and invisible members have been the same for 1 s (`readSeq` is not compared), C is online, and has
   not been heard `PLAYING` since the pair re-formed. One such report ends the claim for good.
7. No more than 60 s have passed since the connection ended, and the room has had fewer than 3 of these restarts in an hour.

What is noted of a player is dropped when it leaves the topology or goes offline, so an old `PLAYING` never counts.

### 11.3 The restart
- **C inherits P's record:** the intent and the station given, set before anything is sent. An address this run gave to any
  player is never "left over" from an earlier run, so start-up recovery leaves C alone.
- **A new kind of move.** Its guard ignores what C holds, which may be anything, and requires `STOPPED` or no media, conditions
  3 and 4 again, and the 60 s, all in the final check. A reload that waited in the queue too long is dropped there.
- **It has its own debt**, with its target, volume limit and deadline: at most 5 tries, ended by a command, by C playing, by
  shutdown or by the 60 s. The "owed" of 3.5 goes only to the station and accepts less.
- **As short a silence as the speakers allow.** The relay still holds the station (it stays open for 60 s after its last
  listener), so its audio is there at once. What is left is the 1 s above and the speaker's own load. On 2026-12-24 the pair
  settled within 0.4 s; if it moves again after the load, the debt below tries again.
- **To the relay** if the station gives audio within 2 s (waited for off the tick) and the room may be moved (3.1); else to the
  station. It counts towards the 3 reloads in 15 minutes, and a move to the relay starts the 5 s connection check. No ramp may
  cover the room in either direction.
- **Volume first.** The speaker that was away keeps its own. In the same hold, under C's write lock and through `MemberWrite`:
  C's volume is read and, if higher, set to the lower of P's and the room's cap. It is never raised. Then the speaker is read,
  then the load is sent, with no wait between those two (3.1). If the volume cannot be read or set, nothing is started.
- It shows as a `reload` in `GET /v1/commands` and the events. Every restart is logged, and the third in an hour adds a warning
  that a speaker of the room keeps leaving.

### 11.4 What it does not cover
- Somebody who presses stop in the Sonos app, or on the speaker, within 10 s of a speaker rejoining is overruled, once. A
  second press works, because the claim is spent.
- The other speaker returning while the primary plays, and a speaker that leaves and takes the music with it. Neither has been
  seen to stop the music. P6 shows whether they do.
- Favourites that play directly, and streams.
- Why the speaker leaves. This hides one effect of it.

### 11.5 Where it goes
A new `RejoinWatch` in `command`, told of topologies and rendering reports by `RelayObserver` (which only takes notes) and
deciding on the supervisor's tick. The new move and its guard go beside the existing ones. No change to the API.

### 11.6 Tests that matter
- The sequence of 2026-12-24 restarts the favourite on C exactly once, with the connection ending before the topology and after
  it, with P's `STOPPED` heard and never heard, and with C holding this favourite's relay address, another address or nothing.
  Start-up recovery sends nothing.
- The primary vanishing during a relayed favourite, the other speaker carrying on, and the primary returning ten minutes later:
  restarted once.
- **Not** restarted, each on its own:
  - the pair paused, the primary vanishing, the other speaker reporting `PLAYING` and then `STOPPED` as the room, and the primary
    returning, at once and hours later;
  - a pause accepted before the stop but still waiting for its locks, and one between the stop and the restart;
  - the notifications of a half-hour outage arriving together, with a stop in the app during it;
  - a primary that was playing when it vanished hours ago and returns `STOPPED`;
  - a ramp running, ended by its own pause, and ended 59 s before; a muted room;
  - another room in P's group or C's; P paired in the app with a speaker that was a room;
  - C already playing, or playing for a moment within that second; 11 s between connection and topology; 61 s; a fourth in an hour;
  - shutdown at each step.
- A louder C is turned down before the first sound, also to the cap, and a quieter one is not raised.
- A pair that re-forms twice; C offline at first; a first call that never arrives; the station no longer served.

### 11.7 What the speakers did (P6, 2026-12-24)
The primary C was powered off and on, and then put to sleep and woken, during a relayed favourite. No command was sent.
- **Both ways the music carried on by itself**, after a gap of 2 to 5 s: P took the stream over when C left, and C when it returned.
- **Leaving:** P leads its group but stays invisible for up to 37 s, so there is no room for that time. Then P is the room.
- **Returning:** first two groups with a visible P and a visible C, both with the room's name; then one group led by C with both
  visible; then P invisible in it, for a moment in a group with no coordinator; then the normal shape. 9 s in all.
- Every member carries the same `ChannelMapSet`, which names both. **Condition 1 of 11.2 must be rewritten around it** before
  this is built: as written, it would not have fired here.
- **Why it stopped that morning (probable, not proven).** C fetches the stream itself when it takes over. In the test it had been back
  for 19 s by then, and the service's topology named it. That morning it had been back for about 1.6 s, and the topology
  that named it came about 0.3 s after the stop. The relay closes a connection from an address its topology does not name, and logged
  nothing about it.

### 11.8 What the review changed (2026-12-24, one reviewer, two lenses)
The first draft timed the stop by its report, which a network outage can deliver half an hour late; read the command count at a
report, which could miss a pause; ignored mute; and leaned on a reload that refuses a speaker holding another address. It also
covered the other speaker's return by `BootSeq`, which nothing has shown to be needed.
