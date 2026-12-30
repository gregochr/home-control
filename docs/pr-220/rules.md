> Copy for the parked branch, 30 Dec 2026. THE RULES in force (pr220-decide-v3.md). Never merged to main. File names it mentions that are not in
> docs/pr-220/ (signoff-220/, triage and audit notes, patches, scripts) were working notes and are not kept here.

# PR 220: Restore.decide, version 3 (planning, 29 Dec). THE ONE TO BUILD; replaces version 2 whole.

Both reviewers: the structure and the row order hold, no further design round. Version 3 is version 2 with their definitions.

`decide(RoomFacts, Observation, Evidence, now) -> RESTORE | WAIT(until) | LEAVE(why)`: pure and total. `RoomFacts.on(Event, now)`: pure too.
The shell only does I/O: finds the leader, takes its lock, reads, asks, applies the answer IF the facts it was asked with are still the room's
(else it asks again with the same observation), asks again right before the send with everything fresh (facts, evidence, leader, now), sends, feeds
the outcome back. Every WAIT carries a time, never later than madeAt + 10 min.

## 1. Words
- SOUND on our relay: PLAYING, and audio sent since `from` to a listener that may be the room's and that connected since `from`; at a read made at or after `due`,
  also to an older one that is connected at that moment. On the station's OWN address: PLAYING reported or read since `from`. It is sound for every cause. What the load was to replace (`wasThere`) never has, by a report or a read, even if it is a station's own address. No other address has sound: PLAYING what was replaced, or something chosen, pays nothing (rows 14 to 18 judge it).
- HEARD: SOUND at some time since `from`, on the address that was LOADED. PLAYING on the relay with nobody connected is not heard.
- LAST INTENT, in two steps. (1) The LAST PRESS for the room: the latest by the time it was PRESSED, play or pause, whether accepted, refused (503, 429), expired or dropped. (2) That press against the last
  thing a person did at the speaker (stop, pause, start), by the time it was seen: the press counts from when it RAN, if it ran, else from when it was pressed. The later of the two is the last intent. What a
  toggle wants is what it did when it ran; until then, the opposite of what was shown. So a refused play after a pause that never reached the speaker makes what was owed collectable again; a toggle that runs as
  Play after the speaker stopped is music (evening K1); a play that runs late after a newer pause was pressed is not. A start or stop that our own command explains is not a person's. A PLAY-OR-PAUSE that ran and did nothing is as if never pressed. Every other press counts whatever came of it: a pause that finds the room silent already is a pause.
- ORDER: everything told carries the time it happened, not when it was told. A report from before `from` pays nothing; which press or act is the last intent is said above, and nowhere else.
- UNANSWERED addresses count for 10 minutes from their send, no longer. They are counted per CALL: two calls to one address can land twice, and each landing uses up one, the oldest. LANDING is a change seen TO that address, or to STOPPED on it, after the send. A room that stood STOPPED there already when the load went out proves nothing by still
  standing so: the address stays unanswered. Our own quiet swap is an event of its own: it uses up every unanswered address of the room, and the STOPPED it brings is ours.
  A play of something that makes no debt (an album) is the last press like any other: a station's address landing after it makes no debt.
- LAST ALIVE: the latest of: sound in the room; a music press that ran for it; a start of our station in the app or on the speaker; an allowed load of ours landing, a RESTORE's never (it proves that a call arrived, not that music was heard or asked for); a new run hearing the room PLAYING or TRANSITIONING at its start. It is a TIME,
  and for sound it comes in WITH the event that asks (a loss, a judgement, offline, closing), from whoever knows: on the relay's address, when audio FROM THE STATION was last sent to a listener of the room; on the station's own address, the
  event's own time if the room was last seen PLAYING there and the station isn't judged failed, else when it was last seen so. A state a room merely tells (PLAYING with nobody connected, TRANSITIONING) is no sound and moves it not at all.
- One EVENT makes a debt once: the send, the press, this failure of the station, this loss, this spell.

## 2. The debt
`Owed(key, cause, madeAt, from, due, tries, loaded RELAY|DIRECT, delivery ANSWERED|UNSURE, movedSounding, replacedPlaying)`. A cause without a load of ours: loaded is
the address held, ANSWERED. `from` is the one moment every "since" counts from. One debt per room. On the ROOM, not the debt: addresses sent without an answer (each with its key; used up when seen PLAYING there, when it lands, or by a later answered load of it; the open debt's own load landing keeps the debt whole: age, tries and its press, so quickStop still holds; only `from` and ANSWERED change); RESIGNED; closing.

| Cause | Made when | from | First due | SOUND | A STOPPED found by a read is a person's |
|---|---|---|---|---|---|
| LOADED | a load of ours with Play goes out; or an unanswered address lands late (from: the landing) | the send | relay: 5 s with nobody connected, 10 s with someone; direct: 10 s | as in 1 | HEARD; or movedSounding and connected since `from`; or, for a press, quickStop used up or 30 s over |
| PRESSED | a plain play, next, previous RAN on a room holding our relay's address, or the station's own while a debt for it is open | that Play's send | as LOADED | as in 1 | HEARD; or quickStop used up or 30 s over |
| STATION_FAILED | the station its speakers are on is judged failed | the judgement | at once | fresh audio from the station, sent on since `from` | never |
| LISTENER_LOST | PLAYING our relay's address, nobody of the room connected for 30 s, or the last listener dropped as STUCK | the loss | at once | a listener connected NOW, sent audio since `from` | the ending was BY_SPEAKER |
| OUT_OF_REACH | the leader goes offline while PLAYING or TRANSITIONING one of our stations, on the relay's address or the station's own, whoever started it | the first word after the spell (none yet: only rows 1 to 10 are asked) | 10 s after it | audio sent since `from`, whenever the listener connected | SOUND since `from` (TRANSITIONING alone isn't enough) |
| LEFT_OVER | a new run first hears PLAYING or TRANSITIONING on a relay address nothing serves | that report | at once | never | never |
| HANDED_BACK | shutdown begins, the room PLAYING or TRANSITIONING on an address of this run, nothing owed | the shutdown | at once | doesn't end it | always |

- "A person's" (last column, and row 21) further needs: no music pressed, accepted or refused, since the room was last KNOWN TO BE MOVING (evening P): seen PLAYING or TRANSITIONING by a report or a read, or our audio going to a listener of the room, whichever is latest. A press from before that moment takes nothing from the stop, the debt's OWN press (the one that made it) and any before that not counted. When the stop itself happened isn't known to a read, so the press is compared with that moment, not with the stop. This is for a stop found by a READ only: a report's stop has its time, and is compared with the press by it. Restored from version 2: left out by mistake.
- The last column goes by the debt's cause NOW, not by what first made it: HEARD at a press, quickStop and the 30 s belong to LOADED and PRESSED alone, or to a debt whose restore was answered. An
  OUT_OF_REACH debt is judged by its own row, also when a press seconds earlier had made one.
- STATION_FAILED, LISTENER_LOST, OUT_OF_REACH and HANDED_BACK make a debt only if LAST ALIVE is at most 10 min before the event, and that debt's madeAt is LAST ALIVE, not the event: music comes back within 10 min of when it was last heard, or not at
  all (3.5: "a room that was offline for hours never starts by itself"). An open debt gets its age by the rule on new age below, and by nothing else. No debt: the room is left as it is, or swapped quietly where section 7 says so.
- A room our own pause has silenced is quiet from when that pause ran, report or no report: going out of reach makes no debt for it (seed release 1151; STEP-11: a room that was quiet when it went out of reach stays quiet, and a refused play makes no debt).
- A report told while `PlayerHealth` still has the player offline isn't the first word after the spell: the spell ends when a call is answered.
- closing is a flag: an open debt keeps its cause, `from` and column at shutdown.
- New age (madeAt; tries = the restores SENT since the new madeAt, so 0 at a press, and never 0 because a loss was told late): a press that ran, a move, a late landing of a load that is no restore of the open debt, and any event that finds LAST ALIVE later than madeAt (madeAt becomes LAST ALIVE). Otherwise the event changes cause and `from`
  and keeps madeAt and tries. The collector's own restore keeps all three but `from`. Neither a spell nor a press that reached nothing starts the count of restores again: only what is named here does (seed 1471). `due` never moves to before the end of the last restore's wait.
- OUT_OF_REACH holds for the whole spell, and until the room has SOUND or a restore is answered: a listener dropped or a station judged failed meanwhile is a consequence of the same loss, or can't be judged from here, and changes neither
  cause nor `from`. The other way round it does change: a room that goes out of reach with ANY debt open (its listener lost, its station failed, a press or a load of ours still unheard) is OUT_OF_REACH from then
  on, whatever it last said. The debt keeps its age, its tries, its address, `loaded` and `delivery`; so a speaker that died with our call out and comes back EMPTY is given its music (row 12), within the 10 minutes. Where the send is known never to
  have arrived, and nothing was owed before it, there is no debt and nothing changes.
- A send that certainly never arrived is taken out of the memory as if never sent, with the try it was. That needs its failure known within 30 s of the send; known later, it stays, as a load without an answer (UNSURE). What else happened meanwhile (a loss, a judgement, a press) stands by itself.
- A refused press never makes a debt. A press of something else replaces it. Only a STATION's load makes a debt: a play of a queue (album, playlist) ends one and never makes one.
- A plain play of a room that has SOUND is HEARD at the press.
- A silence REACHED the speaker when our pause was answered, or a report or read shows the room going quiet by it. A room found quiet that was quiet already, or for another reason, proves nothing of a pause that never arrived (seed 291).
- Only a silence that REACHED the speaker keeps a cause from making a debt; one that didn't lets it be made, suspended (row 6).
- EXPIRED and GAVE_UP make the room RESIGNED: no debt but by LOADED or PRESSED, until its address changes, music is pressed, a start is seen in the app, or it has SOUND.
- Waits: 10 s after the debt's own load (5 s with nobody connected), then 20, 40, 80, 160, 200 s after the 1st to 5th restore (510 s in all, given up at the end of the last); known to have failed: the back-off only. A direct load, answered and still TRANSITIONING: at least 30 s.

## 3. Reports (RoomFacts.on, with or without a debt)
- SOUND pays the debt. PAUSED is a person's, with one exception: back from OUT_OF_REACH, a PAUSED on an address of ours that we didn't see come (its first word, or a read, with nothing seen moving since the spell) is a state and no change, like a STOPPED there:
  the room gets its music (the owner's "Gets music back"). A change INTO PAUSED seen after it moved is a person's again; so is a pause pressed here, whatever came of it; and PAUSED on an address that isn't ours is their choice. STOPPED from PLAYING or TRANSITIONING is a person's silence (STEP-11; a start in the app is a change into PLAYING from STOPPED or PAUSED only, as there: TRANSITIONING is no state of its own; the first word after a spell is none, unless the room was last PAUSED or STOPPED by a person in the app; a new subscription's first report is none), EXCEPT: cause STATION_FAILED or LEFT_OVER; LISTENER_LOST
  not ended BY_SPEAKER; a MOVE's relay load nobody connected to (a PRESS's load has quickStop for that, see below); an OUT_OF_REACH debt until it has SOUND, but only for a STOPPED on an address of ours or an empty one (ours here: any RELAY address of ours with no audio going to it, whichever station's, as a dead connection may be running out; and the debt's own station's own address. Another station's OWN address needs no relay: seen PLAYING, it was chosen) (seen PLAYING or TRANSITIONING on any OTHER address since the spell, what follows there is a person's: their stop, or their album at its end; but on the address our load was to REPLACE only once it was seen PLAYING there since: TRANSITIONING and then STOPPED
  can be the old music failing to come up, chosen by nobody, or a person stopping it while it opens: "nobody's" only as section 20 has it, and then rows 13, 16 and 17 go on to our music); our own load's STOPPED as 3.5 defines it; an unanswered address that
  lands. The relay's endings are asked before the STOPPED is judged. quickStop as today.
- The exceptions that hang on a CAUSE (STATION_FAILED, LEFT_OVER, LISTENER_LOST, OUT_OF_REACH), in reports and in the table's last column, hold until a restore of that debt has been
  ANSWERED. From then on the room is judged as after any direct load: a STOPPED is someone's, reported or found by a read alike, if the room was seen TRANSITIONING or PLAYING since that answer (by a report or a read). Seen neither, the load may have
  failed: LOADED's column decides (quickStop and its 30 s only for a debt with a press of its own: any other goes on to its next try), and the 5 tries bound it (can't be told apart if both reports were lost). A refused or lost restore changes nothing.
- A STOPPED that is OURS (a landing, our own load's, our quiet swap's) stays ours at every later read, whatever the last column says, until the next load goes out, the room has SOUND, or a new change into
  STOPPED from PLAYING or TRANSITIONING is reported. The same STOPPED told again is no change.
- A STOPPED the exceptions cover changes no intent; the row decides at the next read.

- quickStop, exactly: after a press whose music was not HEARD, one STOPPED within 30 s of that press is undone, whoever caused it (a speaker that can't open an address and a person
  can't be told apart). ANY restore of a room that was STOPPED since that press uses it up, whatever address it stopped on and whether anyone had connected. A second STOPPED,
  or one later than 30 s, is a person's (evenings 4a to 4c, W4). The restore loads the station's own address, so what follows is judged as loaded DIRECT.
- For how long a STOPPED may be our own load's: until that load's Play is answered (or known lost). After that it is someone's. STOPPED or PAUSED on the old address after an unsure load is judged by
  row 16, never undone.

- A STOPPED of a room that doesn't lead silences that room, never the group: the debt goes on with the intents as they were before it (3.5). A STOPPED of a leader that leaves: section 21 (3.5's "within 10 s" goes).
- **A report that may be old news** (one rule for all; "just after" in 3.5 is 30 s). A report has no time of its own, and SEQ orders it only against the same speaker's reports, never against our calls. But it NAMES its address: every saved
  AVTransport event with a TransportState has an AVTransportURI too (sonos/fixtures/lastchange/avtransport-*.xml, all eight, `radio-connecting` in TRANSITIONING among them). So the address decides first, in the one normal form, and time only where it can't:
  (a) It names the address the load REPLACED (or one the room held before that): it is about that music, whenever it comes. It says nothing of the load: it pays nothing, writes no intent, ends no debt. But told after an Offline it is still the speaker's first word, and PLAYING or TRANSITIONING there is still "seen moving", and PLAYING is "seen PLAYING there since the spell" (seeds 238, 1350). No read is asked for. If someone really went back to it, the
      next read, which goes before every restore, finds it there (row 18, or 14 to 17 while the load is unsure).
      But a PAUSED there is a PERSON'S, late or not: our load can bring a STOPPED on what it replaces, never a PAUSED (seed 1224). It counts when the room was seen moving before it in the order of that subscription (since the spell, if there was one; since our own last pause, if one ran), and it is dated just BEFORE the send of the load that replaced the address. So:
      a load that a PRESS made is newer, and the press stands; a RESTORE is no press, so the pause is the last intent: SILENCE, and no further restore. It says nothing else of the load. Music that such a restore has already started plays on: the service never pauses a room by itself (section 19).
      The order against a PRESS: any music press here, accepted, refused or expired, after the room was last known to be moving before that PAUSED: which came first can't be known, and the press stands. But it does NOT stand where a look begun after the press found the room not paused, and a later look found it PAUSED: there the order is known, and the pause is newer (seed 1224).
      Each address that was replaced keeps its own time, and whether the load that replaced it was a press's or a restore: with a press's load the pause is older than the PRESS, not only than its send. A doubted PLAYING without an address counts here too as the movement before the PAUSED. A STOPPED there stays without a word; and a PAUSED that a READ found before any movement was known isn't judged again: what is told after it may be a start.
  (b) It names another address that the room hasn't held: news for certain, someone chose it. It counts at once.
  (c) It names the LOAD's address, one the room did NOT hold at the send, and fits the load (TRANSITIONING, PLAYING): it counts at once. Held already at the send: as (d).
  (d) It names the load's address and may still be from before: STOPPED or PAUSED, or PLAYING where the room was already PLAYING that very address at the send. Only within 30 s after a load or Play of ours is SENT: it changes no fact and asks for ONE read
      (row 3, "being judged"), begun after the call's answer or time-out, whose Seen says what is so, dated by the report where they agree. The read failed: a STOPPED or PAUSED is someone's, as 3.5 has it; a PLAYING said nothing. After the 30 s it counts at once.
      The read is per REPORT, not per load: a read that has answered one doubt doesn't vouch for a report told after it.
      A late LANDING of an unanswered call, when it is seen, starts the same 30 s as a send. So does a PAUSE of ours that ran: PLAYING or TRANSITIONING told within 30 s after it is a start by a person only if the read finds the room moving (seed 495).
      The doubt is about the LOAD only. A report of PLAYING or TRANSITIONING under doubt, (a) to (e), still shows that the room MOVED: SENT after an Offline it is "seen moving since the spell" at once, so a PAUSED after it is a person's (seed 1224); a STOPPED after it stays under its own exceptions (OUT_OF_REACH until SOUND; on the replaced address only PLAYING counts as seen there).
      It sets the movement and nothing else: not what the room last said, no debt's clock, no intent, no payment; and it shows no movement later than a pause of our own that ran since (seed 495). It counts only where nothing has been seen moving since a spell, and is dated no later than just before the newest press, so that it never makes a stop look newer than that press.
      AUDIO shows movement too: ours, sent to a connection of the room MADE since the spell began, a SoundBegins on it included, also when that connection has closed since. Audio written to a connection older than the spell shows nothing by itself: it may be a dead one's buffer.
  (e) It names no address (an event that leaves it out; none saved): within the 30 s as (d), whatever its state; after them it is of the address last named.
  A load that REPLACED NOTHING starts no doubt, and ends the one it started: its address never got there (refused at SetAVTransportURI, or never arrived). The room still holds what it held: reports held back since then are judged as if that load had not been
  sent, by their own times (quickStop's 30 s too). Refused only at its Play, the address did change, and the doubt stands.
  THE DOUBT ENDS, for all of (a) to (e), with the first report that names the load's address and counts, where the room did NOT hold that address at the send: SEQ puts every later report of that subscription after it, so after the load. From then on each
  counts at once, also one that names the replaced address: someone went back to it. Where the room held the load's address already, a report naming it proves no order, and the 30 s stand, but for SOUND: a PLAYING on the
  relay's address with a listener that connected since `from` and was sent audio (section 1) counts at once, HEARD included, and a STOPPED that follows doesn't take that back: it is doubted by itself, and the read decides whose it is.
  The first report of a subscription made after the load was sent can't be older than the load: it counts at once, whatever address it names (a state, as ever, no change).
  A read is never old news. A person's stop in those 30 s still counts: the read finds it.

## 4. The heir
What a room last SAID, and what it waits for, are its own: neither is copied to an heir or a joiner, but an heir that has never reported takes the old leader's.
What a room said as a MEMBER was its leader's state, not its own: when it comes to lead, its first word as a leader is a state and no change, by a report or a read (as a new subscription's first report), so a STOPPED there is nobody's. The
LAST INTENT is the group's: every press for the group, and every act seen at its leader, is written for all the rooms in it at that moment, debt or none, so an heir already holds it.
The debt goes from the leader it belongs to, to the leader of the REST of its group, never back. Who is the rest: the players of the group last seen, without the one that left; if
that leaves one each (a pair split in two) and both hold our address, the debt stays with the leader it belongs to. What the heir gets: madeAt, tries, `from`, cause, and the
intents; between the two rooms' intents the LATER wins. The heir's own newer press wins whole; its own debt for another key stays; for the same key: older madeAt, higher tries.
An heir's OUT_OF_REACH debt waits for no first word of the OLD leader: if the heir is within reach, its `from` is the hand-over and it is due 10 s after it; if the heir is out of reach itself, it waits for its own first word.
So "last PAUSED or STOPPED by a person" (section 3, the first word after a spell) asks the room's last intent, a member's too, whoever led then (seed 509). The hand-over itself says that the heir LEADS: `Inherit` carries it, as the one that hands on knows it from the same topology, and a `Regrouped` of the same change, or stamped before the hand-over, changes nothing in it, whenever it is told; one stamped after it counts as ever. A room that JOINS a group takes over the group's record, intents too; its own ends. After LEAVE CHOSEN_ELSE the debt is kept 10 s for an heir only: it can't be collected at that leader any more, only handed on if a group change turns up.

## 5. Address, classified in this order
UNREADABLE (as NO_ANSWER) > OWED_RELAY > OWN_DIRECT > FOLLOWS (x-rincon) > EMPTY > REPLACED > OTHER.
`wasThere`: the address our last load was to replace, that load UNSURE. NEVER for the address that was loaded, nor for OWED_RELAY. Replaced address not known: OTHER counts as wasThere.

## 6. Rows, the first that fits
| # | When | Answer |
|---|---|---|
| 1 | nothing owed | LEAVE NOTHING_OWED |
| 2 | 10 min since madeAt | LEAVE EXPIRED |
| 3 | a command for the group is accepted and not run, or a stop is being judged | WAIT 1 s (closing: queue the load behind the command; a stop being judged is settled by this read: go on) |
| 4 | silence last, it reached the speaker, no quickStop | LEAVE SILENCED |
| 5 | silence last, it didn't; and since that silence the speaker gave its first word after a spell out of reach (a speaker that was never away gives none: row 6), or closing | LEAVE SILENCED |
| 6 | silence last, it didn't | WAIT (suspended), asked every 5 s |
| 7 | another room leads this music | LEAVE HANDED_ON, if the heir is known (closing: the shell asks for the heir at once); not known: the debt stays, WAIT 1 s (closing: go on ONLY if the read finds an address of ours there, else LEAVE CHOSEN_ELSE: never over an empty speaker, nor over what isn't ours). A debt is never handed to nobody |
| 8 | the group changed under 10 s ago, not closing | WAIT until then |
| 9 | music asked under 10 s ago, nothing loaded since, not closing | WAIT until then |
| 10 | NO_ANSWER | WAIT 5, 10, 20, 40, 60 s, no try; closing: LEAVE UNREACHABLE (no quiet swap) |
| 11 | FOLLOWS | WAIT until 10 s after it was first read (kept in the facts), then or closing: LEAVE CHOSEN_ELSE |
| 12 | EMPTY, cause OUT_OF_REACH, no SOUND since `from`, nothing else seen PLAYING since the spell began | on to 21 |
| 13 | EMPTY and wasThere | on to 21 |
| 14 | EMPTY (12 and 13 need it STOPPED or PAUSED) | LEAVE CHOSEN_ELSE |
| 15 | wasThere, PLAYING or TRANSITIONING, but not on a RELAY address of ours with no audio going to a listener of the room that is connected now: nobody hears that, on to 22 | WAIT, asleep: a report wakes it, else asked every 60 s; closing: LEAVE CHOSEN_ELSE |
| 16 | wasThere, STOPPED or PAUSED, and it was PLAYING there at `from` or since, and no music pressed since but for the debt's own press; never while the cause is OUT_OF_REACH and nothing has had SOUND since, unless it was seen PLAYING there since the spell | LEAVE STOPPED_BY_PERSON / PAUSED |
| 17 | wasThere, STOPPED or PAUSED | on to 21 |
| 18 | REPLACED or OTHER; or OWN_DIRECT when loaded is RELAY and ANSWERED | LEAVE CHOSEN_ELSE |
| 19 | PLAYING on OWN_DIRECT; or on OWED_RELAY with SOUND as the cause's column says, not closing | LEAVE PAID |
| 20 | PAUSED, not known to be so already before the last music press, nor so unseen since a spell out of reach (section 3). A pause of OURS that ran makes the room known PAUSED from when it ran, report or no report; before or after goes by `seq`, never by equal times | LEAVE PAUSED |
| 21 | (gone: a person's stop is written as the last intent when it is seen, section 12, so row 4 answers) | - |
| 22 | before due, not closing | WAIT until due |
| 23 | 5 tries, not closing | LEAVE GAVE_UP |
| 24 | OWED_RELAY or OWN_DIRECT: STOPPED, TRANSITIONING, or PAUSED from before the press or unseen since a spell; OWED_RELAY: PLAYING without SOUND, or closing; what 12, 13, 15 and 17 send on | RESTORE |
| - | anything else | can't happen: a whole walk of the inputs proves it |

LEAVE PAUSED and STOPPED_BY_PERSON write a silence dated from BEFORE the read began. RESTORE uses up quickStop, after the second asking and before the send. The second `Play`
inside one load asks only rows 1 to 6. The favourite not listed yet: WAIT 5 s, no try; gone: the room is cleared, as today.

## 7. The quiet swap (no Play)
When: a silent room on a failed, stale or replaced station; a left-over room first heard STOPPED or PAUSED; shutdown of a silent room; a debt that ended with loaded RELAY and nobody
connected since `from`. Asked again under the lock: the room still HOLDS the relay address being replaced; no debt open; not read PLAYING or TRANSITIONING unless silence is last.

## 8. Invariants (whole walk, and the random test)
RESTORE never: with silence last, but for quickStop; on NO_ANSWER or FOLLOWS; on REPLACED or OTHER unless wasThere and not PLAYING; on PLAYING anywhere but OWED_RELAY; on SOUND unless
closing; for a room that doesn't lead; after 5 tries unless closing; after 10 minutes. The same input asked again never turns WAIT into STOPPED_BY_PERSON (but for the waits of rows 8 and 9, which only put the question off). Closing never answers WAIT but for a queued
command. One event never makes two debts. One debt is never collected in two rooms.

## 9. Sentences of 3.5 that change, for the PR text
"A debt already paid is not opened again ... stays silent" (now: a listener dropped as STUCK, or a dead station, opens one). "Under 10 s old, the room is left silent" at shutdown (now: music).
Can't tell, added: a person's stop whose report was lost while our relay dropped that listener as STUCK; a pair split in two with both on our address.

## 10. Order: the memory merges by stamp, never by arrival (29 Dec; the gate before wiring)
**Stamps, given at the source, once:** a press: its acceptance number and time, told when accepted (or refused), not when it runs, and IN the memory before the 202 or the refusal is answered: number and entry are one step, so a DECISION sees every press stamped before it (seed 450); "ran", "failed", "never arrived" are events that name the press. A load of ours: its number,
at the send; its answer names it. A report: a Mark taken where the notify leaves its Lane, which has already put one subscription's SEQs in order and dropped doubles: don't build that a second time, and don't take the Mark later, on the thread that handles it. A read: a number, with the time it began and ended. A relay judgement: a Mark when it is MADE, which gives its place; the event it judges (this drop, this failure), and that event's time, which
becomes the debt's `from`. A judgement of something older than the open debt's `from` changes nothing.
**Merging:** `RoomFacts` is a fold over events IN ORDER OF STAMP. Beside the facts the room keeps the events of the last 60 s and the facts from before them (so that a press or a send can still be taken out), and takes in an event at most 30 s late. An event told late goes to its place and the fold is
run again from there; one told twice (same source, same number) is nothing; one older than the 30 s is nothing, and counted. So `on` itself never thinks about order: it is given events in order, always. A LEAVE holds only for the debt it was decided on:
it carries that debt's number, cause, `from` and tries, and when the fold, with news stamped earlier, no longer finds that debt at that place, the LEAVE and the silence it wrote are nothing and the room is asked again (the shell's "if the facts are still
the room's", kept in the fold too). What was already
sent stays an event like any other: the past isn't undone, only what is remembered of it.
**One source's order is certain** (acceptance numbers; SEQ within one subscription). **Between sources it isn't:** a report received after a press may have been sent before it. No stamp cures that. There the RULES decide,
and stay: a start in the app only from STOPPED or PAUSED and not explained by an earlier play of ours (3.5); a STOPPED until our load is answered; quickStop. A new subscription's first report is a state, not a change.
**Property test on the memory alone, the gate:** random sets of stamped events for one room and for two that group; each set told in order, then in random orders, with every event delayed up to 30 s and any told twice:
the facts must be EQUAL after the last. No exceptions list: what can't be told apart has the same stamps by definition. Then a second property for the rules between sources: swapping a press with a report received
within 1 s of it, where 3.5 calls them indistinguishable, never makes music after a deck pause.
All stamps are `Mark` (one order for commands, reports, loads and reads); the event's own number (command, load, read, notify) makes a double recognisable.

**Play-or-pause, open for the owner (29 Dec).** `playpause` asks the speaker when it runs and may send Play (API.md, PLAN 5, AGENTS.md, since step 2); 3.5: "if it runs and sends the other one, that counts". This PR keeps that.
Should the button do nothing when the room was shown playing and has stopped by then? That changes the endpoint, not this decision: with it, K1 would send no Play and owe nothing. So the memory must take what the
command DID from its run event, and never work it out itself: then only the command changes if the owner says yes.

## 11. Four checks after every step of every random run (29 Dec)
Judged by what HAPPENED (the run's own diary of presses, sounds, stops and sends), never by the code's records: a fault that makes a false debt also gives it a fresh age, tries and cause.
1. **Not late.** A press that never ran allows no load; it only lifts an earlier silence (check 2). A load of ours with Play goes out at most 10 min after the last of: a music press that RAN here (or on the leader it joined); our station really sounding in the room; a start of our station in the app or on the speaker; a load of ours that is no restore, itself allowed, really landing; a new run hearing the room PLAYING or TRANSITIONING at its start. A quiet
   swap is none of these, and neither is anything a room said, a debt being made, or a restore.
2. **Not after quiet.** Never over what someone chose instead (another source, or another station than the one owed, chosen in the app, opening or not; the owed one chosen there is music for ours), until our music is asked for again: a music press here, or a start or choice of the owed station there. Never while the LAST INTENT (section 1) is silence, but for the one quickStop: the stop it undoes is no silence any more, so that restore's own later tries are allowed too, until a NEW stop, pause or silence pressed.
3. **Not without end.** At most 5 restores since the last of the events in check 1, whatever debts the code made in between; one more at a shutdown.
4. **Not forgotten.** Music comes back. If the last intent is music, our station sounded or was asked for within the last 10 min and stopped or never came by no person's act and no other choice, and the world has been able to play it without a
   break (the speaker reachable and taking loads, the station alive on its own address, no regrouping) for 210 s of those 10 min plus what a station needs to open, then the room sounds, or 5 restores really reached it. The same after 60 s plus the opening if no restore
   went out since the last event of check 1 (nothing has been tried, so no long wait may hold it back). Asked at the end of each such stretch, not at each step. "Asked for" means a press whose load reached the speaker or may have
   (timed out, the speaker died with the call out). One that certainly never arrived asks nothing of a room that was quiet and owed nothing (3.5: a refused play makes no debt), but does lift an earlier silence. Not asked of a plain play on the
   station's own address with no debt open: that is a play like any other on a Sonos, and this PR doesn't mend it (outside its scope, counted apart, not an excuse). Checks 1 to 3 catch music nobody wants; this one catches silence nobody asked for.
The diary is written by the test from the steps it gives, not read from RoomFacts or Truth. It notes a person's stop when it HAPPENS, report lost or not: check 2 then holds from the first moment the service could
know (a report, or a read that finds it, the room having been seen moving since the last answer), and what falls outside that is counted by name, never passed over in silence. A check that never could have failed proves nothing: each is shown red with a fault put in.

**The speaker and the debt (29 Dec).** Loads sent and unanswered addresses belong to the SPEAKER they went to; a debt goes to an heir without them, and an answer finds its debt by the load's number. The debt's own address is ours when
STOPPED; PLAYING there, when it isn't the address of the debt's station, was chosen by someone: CHOSEN_ELSE.

**What no service could know** is counted by name, with its number per 4,000 runs, and the test fails if a name it doesn't list turns up or a count jumps: an act at the speaker whose report was lost and that something newer had replaced before any read; a stop whose report was lost and that no read found before the station failed, the listener was
dropped, the speaker went out of reach or a new run began; a PLAYING still on its way when the quick stop is judged; a station that opens and stops by itself with a report (3.5: someone's); a timed-out call that lands after its address was seen PLAYING or was
answered again (its stop reads as anyone's); one that lands more than 10 minutes after its send (section 1: it counts no longer; the stop it brings, no music); a play that timed out over a pause whose report was lost (row 20: quiet); stopped at the speaker while out of reach
(the owner's "Gets music back"); sounded on its own address while out of reach, so that LAST ALIVE is older here than in truth; stopped by a person between a failure of ours and the first answered restore for it, the speaker not yet STOPPED by the failure itself (a spell out of reach is such a failure too, until the room has SOUND, on an address of ours only) (it was about to stop anyway; a PAUSE there is still a pause, never
excused); a stop found by a read with a music press since the room was last known to be moving (section 2, evening P); a debt that a shutdown could not deliver (speaker out of reach, send failed or unanswered: the memory ends with the run); a timed-out call of a run that lands after that run has ended (the new one finds a STOPPED room and knows of no
load: it swaps quietly, never plays); (a LIMIT we chose, not something unknowable: counted under its own heading) a station that is dead on its own
address too: the restore opens, then stops, and that reads as someone's (3.5), so the room stays quiet when the station returns, as on any Sonos (the same after a press whose quickStop is used up, nothing seen moving); a silence that never reached the speaker, forgotten by a run that was killed; a debt open when a run ended without a shutdown (the
memory is gone; LEFT_OVER takes what still plays); stopped on a MOVE's relay load that nobody had connected to (3.5). Such a name excuses the one verdict it explains, never the rest of the story, and none should touch more than about
2 in 100 stories: more means the story draws something rare too often. Each run prints
its counts, and the test fails if more than 5 in 100 stories have an excuse at all. A call that timed out lands within 15 s in about 90 of 100 cases, within 2 min in 9, and between 2 and 11 min in 1, so that both sides of the
10 minutes an unanswered address counts are played (assumed, for the unproven list).

## 12. One way to see a speaker (29 Dec)
A report and a read say the same thing: this speaker, at this address, in this state. They become ONE event, `Seen(mark, room, address, state, from REPORT | READ, firstOfSubscription, evidence)`, folded by one function. A read's Mark is
taken when it BEGINS, so whatever is told while it runs comes after it. A read whose state differs from the last one seen is a change whose report was lost, and means what the report would have meant: a start in the app, a person's
stop or pause, our own stop, sound that pays, what the room last said. What a stop was (`whose`: a person's, or ours and by what) is found in ONE function, at that event, kept in the facts, and never worked out again: `decide` reads it.
So: the last column of the causes table and section 3's exceptions are one rule, asked once. Where their words differ, section 3's hold. Rows 16, 20 and 21 ask only what the facts say of the stop or pause last seen.
What a read can't know stays different by nature, and only that: it can't say WHEN the change came (it dates it at its beginning, and the 30 s of quickStop then count to there), and a failed read says nothing. From that follows the one difference left (section 2, evening P): with a music press between
the last look that saw the room moving and the read, a stop found by the read is taken for older than the press, where its report would have said newer.
Test: any story, with any of its reports lost and a read in its place before the next event, gives the same intent, the same debt and the same `whose` as with the report; not asked of a story with a music press in that stretch, and those are counted. A third property beside section 10's two.

## 13. Targeted runs, and the old call that lands after a newer one (29 Dec)
A case is never made rarer to fit under the ceiling of excuses. If the main run draws it thinly, a TARGETED run of its own draws it thickly: some hundred stories, its excuse rate printed on its own and not under the 5 in 100, and every verdict that
isn't excused must pass. First such run: a timed-out call for X lands after a newer load of X was answered.
What the service can know there: the stale call lands in the speaker, not here, so no stamp can drop it: the service sees a change to STOPPED on the address it wants, as after a person's stop. Taking such a stop for our own as long as an old call may
still land (10 min) would undo a person's stop: music after quiet, the worse fault. So it reads as someone's: quiet, until play is pressed. Excused is that one silence, nothing after it, and no music anywhere.
Possible evidence, for the real-speaker list: whether a landing SetAVTransportURI shows itself in the event (the URI told again, a new track, no TRANSITIONING before STOPPED), which a stop in the app would not. If it does, this becomes a fix.

Second such run: a station that opens and stops by itself on its OWN address. The main run draws it as often as a real station might (about 1 load in 100, assumed), the targeted one in nearly every story. On our relay's address it is no excuse at
all: there the relay knows that the station ended and not the speaker.

- **The INSIDE run, aimed again (29 Dec).** Since our own events have no delay (section 14) it was green because it tested little. It is about the hand-offs that other threads really make: a speaker's report from its Lane, Offline, SoundBegins, Judged, Joined, Regrouped. In it one in 4 of THESE is up to 5 s late, and every story has at least
  one of them stamped before a decision and told after it: HOLD the event across a decision for it, don't wait for luck. The speaker check's full read is one of the kinds. The run prints, per kind, how often a crossing CHANGED the answer, and fails under 20 for any kind.
  It must catch faults that are put in on purpose, each by itself, each red in THIS run: (1) events folded by arrival, not by stamp; (2) a LEAVE, and the silence it wrote, kept after earlier-stamped news took its debt away; (3) an Offline told late dated by its telling, not its stamp; (4) a late Judged applied to a debt younger than it; (5) the room isn't asked again after an event told late; (6) the heir learns late that it leads.
  A story that CRASHES is red, with its seed, in every run; a run that doesn't finish has no count; and a crash is never the proof of a fault.
  A targeted run that is at 0 without such a proof is not counted as green in any total: it is quoted as "proves nothing yet". That goes for every targeted run.

## 14. Two delays, never one (29 Dec)
OUTSIDE, before the stamp: a report on its way from a speaker, a SOAP answer, a speaker's silence until it is noticed. Seconds to minutes; the Mark is taken when it arrives or is noticed, so it changes what is known WHEN, not the order.
INSIDE, from the stamp to the fold: every event, a report's too, is stamped in this process and handed on in it. NO delay at all: a press accepted or refused (section 10), what section 15 has told at once, and whatever the thread that holds the coordinator's lock did itself: a command run, a plain play, a press's own load and its answer, another album played, Left, Inherit.
  "Waiting" is told by the thread that ACCEPTS the command, in one step with its place in the queue.
  That holds only because the wiring tells them in the same step, INSIDE the lock, through no queue: a condition of the wiring, with its test. Delayed as before: reports, Offline, SoundBegins, Judged, Joined, Regrouped. `PlayerHealth` marks a player offline (at once on a hard failure, else at the second silent check, 10 s or more after the first) and calls
its listener directly, outside its lock. So: 95 in 100 under 50 ms, the rest under 2 s, 1 in 500 up to 5 s (a queue behind a call that hangs); the shares are assumed. What the relay itself says (SoundBegins, Judged) has no outside at all. The stories draw the two apart. Section 10's property test keeps its 30 s: it is about the fold being right whatever happens.

- **A lost report leaves a GAP.** A speaker doesn't send a failed NOTIFY again, but its SEQ goes on (UPnP eventing), and the service sees that: `SeqTracker` answers GAP for the next event of that subscription, whose CONTENT IS THROWN AWAY, and a full read takes its place (`Lane`, `EventProcessor.gap`; PLAN 5.7). So in the stories, for EVERY lost report and not only one lost in transit:
  the speaker counts on; the next event that arrives tells nothing itself but asks for a read, folded as a READ (section 12), at the time it begins; that read can fail like any other. With a new subscription (a reboot, or a renewal that fell in the spell) SEQ starts at 0: no gap, a first report. If nothing arrives any more, the 60 s check is what is left. Volume and mute are another subscription: they show no gap here.
  The gap's read has the delay and the discard rule of the speaker check's (section 18). The gap ITSELF says that something was missed, never what; after a spell the subscription usually lives on, so the gap alone then proves no act of a person.
  What the read FINDS is judged as ever (section 12): a STOPPED or PAUSED where the room was last seen moving, by a report, a read or our audio, is a change, and means what the thrown-away report would have meant: a PERSON'S stop or pause, silence, never undone. It isn't "unclear", nor a failure to recover from, because a gap brought it.
  The exceptions are those a REPORT has too, and no others: section 3's causes (our station judged failed, a speaker back from a spell with no SOUND yet), our own load's stop, quickStop for music not yet HEARD. The read is folded at the time it BEGINS, as every read; only the CHANGE it finds, if any, is dated by the arrival of the event that was thrown away, unless an act of ours that ran (a press, a load, a pause) lies between the two: then by the read (and evening P holds as ever). So: a music press accepted AFTER that arrival is newer than the stop, one accepted before it isn't made newer by the read being late.
  Every excuse for a LOST act now also needs: "and no later event of that subscription arrived, whose read was answered while the speaker still showed it" (lost act gone, lost pause, both stop-read-after, never seen moving, "not someone's" where the stop was lost, section 17). Not the late pause; and "still on its way" doesn't count a lost report. The counts are taken again after it, and the ceilings only go DOWN.
  A report in transit as its speaker goes out of reach is lost: for a very short spell that is our CHOICE, not a fact (GENA doesn't repeat, TCP does, for up to 30 s): on the unproven list.
  A Sonos reports a new track or stream title on the same subscription, so in life a gap shows sooner than in the stories: they are stricter there, and may be.

## 15. After the audit of the stories (29 Dec; audit-220-stories.md)
- A call out when a speaker dies is lost, or lands as section 11 has it. It isn't kept for the speaker's return.
- "A plain play of a room that has SOUND is HEARD at the press" (section 2) binds the diary too: a stop after it is a person's.
- What check 4 asks of a room back from a spell, or on something else, is in sections 3 and 17; every silence the diary wants for any reason but a person's act has a counted name.
- A stop read as an unanswered call's landing is NO excuse until an evening shows it with a call that never lands. Then it comes back, worded by that evening.
- A station that ends by itself on the RELAY's address is drawn again; the service must cope with it.
- The ceilings are asserted always, reds or none. A count is quoted with its targeted runs, never the main run alone.
- The main run draws releases as in life. The final gate also passes one run of 4,000 at the old density (a release in nearly every story), with no unexcused red: its excuses are printed, not capped, each name's count beside the last one signed off, and a name that isn't listed fails it, as it does every run, the targeted ones too.
- Assumed, for the unproven list: a speaker back from a spell doesn't stay TRANSITIONING; a player that leaves a group is quiet (PLAN 5.4 says so of a coordinator only).
- For the shell: what it read, what it SENT, what came of it, and that it is CLOSING are told to the memory at once, before the room is asked again: else it sends a second time what it has just sent (check 3, seeds inside-94 and inside-262).

## 16. Who may change how the code is judged (29 Dec)
The checks, the excuses (with their ceilings) and the draw weights each have a file of their own, with nothing else in it. A change to one of them, or to anything else that decides a verdict (the Diary files, Act, the Household files, EveningRoom, EveningShell, Book, RandomStoryTest), or to sections 11 and 13 to 17 of this text, counts only once the independent reviewer has signed it
off: not the builder, nor the planner who writes this text. Until then a count is quoted as "not signed off". The reviewer gets the commit, its sentence, the count before and after, and every seed that turns green or becomes excused.
Sign-offs are listed in audit-220-signoffs.md: commit, verdict, date.
A count is always: red of all runs together (main and targeted), then each run, then excuses by reason, the limits we chose apart.
Before PR 220 merges, the reviewer audits the whole harness against main once more, as a merge condition.

- **ONE COUNT SCRIPT, on the branch** (`scripts/count-stories.sh`; twice a private wrapper hid an error). It runs every run there is and is the only source of a quoted number, the builder's, the reviewer's and mine alike.
  It prints: the commit, and whether the tree is clean (a count of a dirty tree says so in its first line); per run: stories planned, played, crashed, red, and red by check; the totals; excuses by reason, each beside its last signed count and its ceiling, "limits we chose" apart; the red seeds.
  The planned numbers and the list of runs stand in the SCRIPT, so a run that is missing, renamed or shortened shows. Exit 0: all played, none red. Exit 1: all played, some red. Exit 2: a crash, a build or tool error, a run missing or short, a report older than this start; then it prints NO total, only what failed.
  It has a test beside it, as the other scripts have (made-up results, no Maven): a crash, 3 of 400 played, a run missing, an old report, a build that fails, each exit 2 and no total. It is a file that decides a verdict: a commit of its own, the reviewer's sign-off, and the reviewer runs it again for every sign-off.

  The reviewer's additions (29 Dec), all in force:
  - Exit 0 also needs every test green. An excuse over its ceiling or not listed, a "told too late" above 0, a kind under its floor, a targeted run without its proof: exit 1, each by name. Red count and test result that don't agree in any other way: exit 2.
  - A story is played when it has ENDED, by seed, each seed of the planned range exactly once. Each run ends with an end line; missing, or a line that can't be read: exit 2.
  - Not stale: the script hands each run a start number and wants it back; it compiles in the same call; commit and clean tree are checked at the start AND the end, untracked files count as dirty. An unknown or a skipped run: exit 2. It takes no seeds, faults or Maven arguments from outside for a full count.
  - It also prints: each red seed with its check and line; the excused seeds with their reason; per targeted run how often each kind crossed a decision and which faults were shown red; at exit 2 the crashed seeds with the exception's first line; and the difference by seed from the last signed count (green, newly red, another check, newly excused), which is
    a file on the branch, changed only with a sign-off.
  - Tests too for: over a ceiling with no red; a failed test with no red; a seed twice and another never; an unknown run; a cut-off report; a tree changed during the run.

  After the reviewer's trials (seventh round): the script compares every excuse with its ceiling ITSELF; an unreadable `git status`, a missing signed file, one that names an unknown run, or a total that isn't the sum of its lines is exit 2; the names of the faults, kinds and floors stand in the script and each fault counts once; `MAVEN_ARGS`, `MAVEN_OPTS` and `.mvn` settings from outside don't get through.

  Eighth round: ceilings stand PER RUN, as the table in audit-220-signoffs.md has them; set again, only downwards, once the gap has its final form. A proof line holds fault, seed and check: the seed is red under the fault by the check that the script lists for it, isn't red in the honest run, and is no crash.
  Faults beside the inside run's six: stale-call-undone and landing-not-ours (stale); release-forgotten (Closing makes no debt) and release-undone (a restore over a wanted silence) (release); self-stop-undone (self).

  The check that each fault of the inside run must turn red: arrival-order 2, stale-leave 4, offline-dated-late 4 (late in its PLACE in the order, not only its time), late-judged 2, not-asked-again 4, heir-leads-late 4. Another check only with the reviewer's word.

## 17. Back PAUSED, and what was chosen (29 Dec, as the reviewer has it)
- Back from a spell PAUSED on our address: check 4 asks. The main run draws 1 return in 100 so (ASSUMED: no return seen on a real speaker was, but few of those had been playing); a targeted run ends every spell PAUSED or STOPPED, half and half.
- A choice in the app is a person's act: it needs no excuse and no count apart. Check 4 doesn't ask, check 2 binds.
- A PAUSE at the speaker made before a spell with no speaker check of that room answered in between (the service asks every leader each 60 s, SpeakerCheck; the diary notes those checks), its report LOST (not late), found by no read before it, the room back PAUSED on our address with nothing seen moving since: excused, for the one check 2 verdict on the music that follows. A name and a count of its own. Not for a failed station, a dropped listener or a new run.

## 18. After the triage of "never came back" (29 Dec; triage-220-never-back.md)
- A (row 15), G (row 20), J (section 3, old news) and U (section 1, unanswered) are in the text above. R and S are code against text that stood: "a refused or lost restore changes nothing" (section 3); a start of our station in the app moves LAST ALIVE whatever the last intent was (section 1).
- OP is settled for the code (main 577): a person's pause that the service had neither been told of nor read when the next music press was accepted, that press's load without an answer, and the read finds PAUSED on the address held before. It can't be told from a pause made after the press, and a pause is never undone: SILENCE, row 20.
  Check 4 excuses it by a name of its own, ceiling 5 in 4,000 (reviewer, 29 Dec): the pause is the newest act at the speaker; no report, read or check had told of it at the press; the load has no answer; the read finds PAUSED on the address held before.
  It covers this silence only, until the next press or start, and ends once a landing changes the address or plays.
- A new run's relay has sent nothing: no last-audio time outlives a restart, in the stories as in life (release 568).
- OPEN, no code and no excuse until the text says: K (TRANSITIONING, then STOPPED or EMPTY, once the cause is no longer OUT_OF_REACH), Z (the station dead on its own address, nothing owed), LV (a leader leaves with the debt). They stay red.
- After the reviewer's fourth round: the story variants C2, X2, W2, E2, P2, O3, H3, Q2, the diary's START (3502) and the 60 s speaker check are the ones to build, as audit-220-signoffs.md words them; not the triage's. What they turn red is a fault they hid: no excuse for any of it.
- A report still on its way when its speaker goes out of reach is lost (its draws kept; seed 240).
- Unproven: a speaker reachable one way only (it reports, but answers no call); a spell that nobody noticed; what a Sonos says when its buffer runs empty.
- The speaker check's news comes 1 to 5 s after the look, and is dropped if a report came meanwhile.
- WHEN a speaker is checked (`SpeakerChecks`, STEP-4), in the stories as in life: every 60 s; every 10 s for 2 minutes after a player was MARKED OFFLINE and again after it came back; and at once, 2 s apart at most, when a report comes from a player that is marked offline. The first check ANSWERED after it was marked offline brings it back and is followed by a FULL READ, whatever it finds
  (`LinkReactions.statusChanged`), told 1 to 5 s later. A spell so short that no Offline was told gets none of this. So a pause that nobody saw after a return stays unseen for about 10 s, not 60: the excuses for it (here and in section 17) hold no longer than that, by what the diary notes of answered checks.
- The check compares with what the service was last TOLD (`LastTold`), not with what the speaker last sent: told by a report on its arrival, by the check's read, by a gap's read; not by the read of a restore; empty in a new run. In a new run every player starts as MARKED OFFLINE: checked every 10 s for 2 minutes, and read in full at its first answer.
- "Still on its way" doesn't hold where a check was answered between that PLAYING and the act.
- AUDIO evidence is per CONNECTION: "sent to a listener connected now" and "sent since `from`" count only what was sent after THAT connection was made (`lastAudio >= connectedAt`), never what an earlier one had (seed 2051). A condition of the wiring, with its test.
- Seed 1549: back from a spell PLAYING, that report lost, and a person pauses before anything has shown the room moving (no report, read or check, and no audio of ours to a listener). From inside it is a speaker that came back PAUSED, and that one gets its music (the owner's decision). The code stays. Its name, for check 2: "unknowable: back playing unseen, then paused". All of: back PLAYING or TRANSITIONING on our address, every report of it LOST; then a PAUSE at the speaker there (no stop); nothing told of movement in between (no report, a doubted one counts as telling; no read; no answered check or call; no audio to a connection made since the spell began);
  the first word after that finds PAUSED there. It excuses the one verdict on the music that follows and ends at the next press, start or sound; not for a failed station, a dropped listener or a new run. Ceiling 3 in 4,000 for main and release, 1 in 400 elsewhere, lowered to the count. Not before the full read above is in the stories.
- LEFT_OVER is hardly tested: a new run that ignores the music left on the old run's relay address turns 3 of 1,000 release stories red. In half of the release run's stories music is sounding on the relay when the old run is KILLED, with nothing handed back, and the new run must bring it back; a fault of its own, left-over-ignored, must turn that run red. It is what every release meets.

## 19. The service never pauses a room by itself (29 Dec; a proposal, withdrawn)
Proposed: where a person's pause is told only after our restore went out, pause the room again. NOT built, for the reviewer's reasons (audit-220-signoffs.md, tenth round): all its conditions can hold while someone WANTS the music (started again in the app before our restore, the same station chosen there, an alarm on it); a PAUSED proves only that our load didn't do it, not that a person did;
and it would hardly ever apply, as a radio stopped in the Sonos app reads STOPPED (on the real speakers it read STOPPED, never PAUSED). Whether the service may ever pause by itself is the OWNER'S to decide; until then: no.
What stays: the late PAUSED ends the debt, no further restore. The one restore that was out already is a limit we chose, by name: "a limit we chose: a pause told only after our restore had gone out", check 2, that one restore only, ceiling from the count. It goes with the limits in the release notes.
On the unproven list: what makes a radio room read PAUSED at all (sleep timer, end of an alarm, a voice assistant, a speaker that gives up).

## 20. Back TRANSITIONING on what our load was to replace, then STOPPED (30 Dec, decided after a trial)
Two stories look alike: the old music fails to come up (nobody's), or a person stops it while it opens. A deck play of that same old music after the return changes nothing here (seeds 1498, 1686). The trial of "nobody's within 30 s, once" cured 3 seeds and brought music back over a person's stop in 42 (172 -> 211). In doubt: QUIET. So TRANSITIONING there counts as movement, as the code has it, and the STOPPED after it is a PERSON'S: silence, the debt ends.
It holds for an OUT_OF_REACH debt too, which the code did NOT have yet (a4687710): wherever section 3 or row 16 asks for "seen PLAYING there since the spell", TOLD or read TRANSITIONING there is enough. Row 16's "no music pressed since" means since the room was last known to be moving: an older press doesn't undo the stop (main 476, 2296).
Decided with its count known: 6 stops kept, 25 rooms quiet whose old music failed by itself (172 -> 191). Kept because music over a stop ranks worst, and because v0.6.0 is silent in both.
Except where there is EVIDENCE that the music failed, by the exceptions section 3 already has (our relay judged the station failed, and so on). No exception by time alone.
What it costs, a LIMIT WE CHOSE: a press got no answer, the speaker dropped out, came back opening the OLD music, and that failed by itself: the room stays quiet until the next press. Check 4, by the name "a limit we chose: the old music failing as it opened, taken for a person's stop"; its conditions: audit-220-signoffs.md, round fifteen; ceiling 0 until the count; expected main 1404, release 1404 and 3847, and the 25 of a4687710, each checked against the conditions.
The old text is in pr220-section20-withdrawn.md; its name for check 2 and the fault opening-stop-undone-twice are not built.
## 21. A leader's STOPPED, and its leaving (29 Dec; seed 3823)
Known (PLAN 5.4, API.md): a leader that leaves goes quiet BY ITSELF, and Sonos hands the playback on, so the others play on. Not known: in which order its STOPPED and the new topology reach us. In doubt: QUIET. A wrong quiet costs a press; music over a stop is the fault that ranks worst.
1. A STOPPED stamped AFTER the leave was seen, or after an ungroup of our own was sent: the leave's own. It silences the leaver only, and the debt goes to the heir (evening G2). "The leave was seen" keeps a time of its own: being told later that it leads doesn't move it. A PAIR that splits where both hold our address (section 4: the debt stays with the leader it belongs to): the topology as we parse it doesn't say who left, but the OTHER room does. If a READ of the former member begun after the split finds it TRANSITIONING or PLAYING at the address the group held, the leader left: the debt goes to that room, and the leader's STOPPED is its own, told before the split or after it. (A report from it only asks for that read.) Otherwise a STOPPED at the room that keeps the debt is a person's: silence, the debt ends. No name excuses this case: one was proposed and refused (round sixteen).
2. A STOPPED stamped BEFORE the leave was seen, however short before: a person's, for the WHOLE group, as if nobody had left. Silence for every room of it, and no debt is handed on.
3. Unless the HEIR shows otherwise: a READ begun after that STOPPED finds it PLAYING or TRANSITIONING on the group's music. Then the group wasn't stopped: the leaver only, and the debt goes on. A report from the heir may have been sent before the STOPPED: it only asks for that read. This holds whether or not anything is owed: a leader's stop handed down is marked as such when a follower comes to lead, with or without an `Inherit`, and it asks for its read itself, as a doubt does.
4. The heir of a group that was MOVING (30 Dec, 3823): the group was seen moving on the debt's music, with no spell since, and then its leader left. Sonos hands the playback on, so the heir should be playing. If the first READ of the heir begun after the leave finds it STOPPED or PAUSED on that music, the GROUP was stopped, whatever the leaver's STOPPED is stamped: silence, and the debt ends. TRANSITIONING says nothing yet: read again. It is only about the DEBT'S music that was moving, and it ends with any press, start, load of ours or spell at the heir since the leave (or between the leave and the hand-over); it never holds at the leaver. Rule 1 stands for the leaver itself, and for a group that wasn't moving (G2): its heir is quiet because of what is owed, and gets its music.
   Assumed, on the real-speaker list: an heir doesn't read STOPPED for a moment in a clean hand-over. If it does, this rule keeps a room quiet that nobody stopped; a press cures it. A limit we chose, counted under section 21's name, ceiling from the count.
The exceptions of section 3 (our station judged failed, and so on) come before all this, as for any STOPPED.
What it costs, a LIMIT WE CHOSE and no excuse of something unknowable: a leave whose own STOPPED overtook the topology, with a debt open and an heir that isn't playing, stays quiet until someone presses. Check 4 counts it by that name: "a limit we chose: a leader's own stop told before its leaving"; ceiling 0 until the count; at the heir only, one silence, until the next press or start or until the heir is told moving; its conditions are those of audit-220-signoffs.md, round fifteen, point 5 (the diary's facts: round thirteen). For it the stories need the leave's own STOPPED on the old address, with a delay of its own against the topology, and an heir that plays on. The excuse "not someone's by section 3: its leader left within 10 s after it" is NOT built.
For the real speakers: does a leaver's STOPPED come before or after the topology, what does the heir say first, what does a member that leaves hold, and does the group's `ID` in the topology (which our parser drops) say who left?

## 22. Names that go, and how a count is quoted (30 Dec, round seventeen)
- "asked no more: the speaker came back paused" is GONE: it excused what section 17 asks of the code. A room back PAUSED gets its music unless the pause is marked a person's. Order: the name out at today's weights (the count goes up), then the code, and only then 1 return in 100 with its targeted run.
- Section 21's name ("a leader's own stop told before its leaving") is taken out too: no story needed it, and the three it took were other faults (main 1269, 2186, release 1894). If a story ever shows that cost it is plain red until a name is signed for it.
- A member keeps no wish that its group has given up: the heir takes the group's wish as it is (main 2186, diary).
- Quoting: only a count from the signed script, with the signed file as signed. At each sign-off the reviewer notes the git blob ids of scripts/count-stories.sh and scripts/count-stories.signed; whoever quotes a count compares them with `git rev-parse <commit>:<path>`.

## 23. The stop after a dropout (30 Dec, round nineteen)
1. The exemption of a dropout's own STOPPED (W8) applies only to a room that has had a dropout of ITS OWN since the debt was made (main 3054: the heir's speaker never dropped out). An heir takes over that the leader's was used up.
2. Used up once per spell. Only an unanswered call to the address where the room STOPPED suspends that counting, not one to another address.
3. A room seen PLAYING as a MEMBER, or between leading and the `Inherit`, on the debt's music since the spell, was seen moving: when it leads, a STOPPED is a person's. This goes before section 4's "its first word as a leader is a state".
4. TRANSITIONING on the direct address doesn't end the exemption (2 stops kept, 35 rooms quiet). PLAYING there pays the debt.
5. Back PLAYING on our RELAY with no audio going to it: the dead connection may be playing out its buffer, so one STOPPED after it is still nobody's. It is an exception to the owner's "a stop after music was seen playing is never undone"; ASKED of the owner, in force until answered.
6. The names for main 2900 and 3054 are refused. "What the person chose does not open" goes: choosing the very station that is owed leaves the wish as it is; choosing anything else ends it, without a name.

## 24. Two answers (30 Dec, builder 6's hand-over)
1. A PLAYING report naming the address of a load of ours, told after a READ that found the room at another address, or STOPPED, PAUSED or EMPTY, is held in doubt ONLY while a call of ours to ANOTHER address is still out, or got no answer less than 10 min ago (it may have landed before that read). A read that found the room TRANSITIONING on that very address denies nothing: that is the ordinary prelude. With no such call open the PLAYING is newer news and counts at once.
   Held, it pays nothing and shows no movement; it asks for a read at once. An answer decides; a failed read drops the doubt and the PLAYING says nothing. A STOPPED or PAUSED reported AFTER a held PLAYING is a CHANGE from it: a person's (in doubt quiet; main 1431).
   A PLAYING found by a read, and audio to a connection made since the load, count as ever. (By the letter it cost 49 red for 31 green; so narrowed 2 for 4.)
2. A dropout that NOBODY noticed (no Offline told, no gap in the reports, no check that failed), the room back PAUSED: the service sees what a person's pause looks like. In doubt quiet, no code. PROPOSED name for check 4, for the reviewer, ceiling 0 until signed: "unknowable: paused after a dropout nobody noticed". If the relay or a check DID show the dropout before the PAUSED was told, it isn't covered and is red.

## 25. From round twenty (30 Dec)
1. Section 23.3 counts "since the spell" from the later of the room's own spell and the moment the debt was made; an heir uses the leader's debt. It holds for a first word PAUSED as for STOPPED (cases A6.1, A6.2 and their PAUSED twins).
2. A READ that fails after a press of ours that got no answer counts as a spell: the room was out of reach, noticed by nobody else (main 3348, release 3118).
3. Section 24.2's name fits only main 1215 and release 1358 (a direct address). On our relay it is code.
4. "Chosen, ended by itself after a spell" and "back going on what is not ours, which ended" are to go: nobody chose that station. 192 stories stand behind them, all on the address our load was to replace, that load unanswered: SECTION 20'S LIMIT. So its cost is far larger than the 25 it was decided on, and the decision is OPEN AGAIN: both ways are counted with the two names out, before any name takes the 192.
5. WITHDRAWN (30 Dec): "back PLAYING is a start whoever asked for the silence". The owner's decision stands above it: a DECK PAUSE is never undone, and a restore after the next dropout would undo it. Section 3's letter holds: a start only where the newest silence was a person's in the app or at the speaker, with no deck pause after it. Main 3664 (app stop, then a deck pause) stays red; whatever answers it must leave the deck pause standing, and no test is changed to fit.
6. SECTION 20, counted (pr220-section20-trial.md): with the two wrong names out 396 red as the code is; "nobody's, once, within 30 s" 300: 155 pressed favourites come back, 51 stops at the speaker are undone. ASKED of the owner, as it is a choice between two things people want. In force until answered: section 20 as it stands, QUIET (v0.6.0 is silent there too). The two names go now, whatever the answer; the stories they hid are red, and no name takes them before the owner has answered and the reviewer has signed.

## 26. From round twenty-one (30 Dec)
1. A sound counts for a debt only if it is LATER than the press that made it; the same second doesn't count (`soundedSinceMade`, main and release 1143).
2. Section 24.1: a denial ends with the call it was for. With no call open that may still land, a PLAYING counts at once.
3. Check 4 (section 11): over a standing silence a sound RENEWS a wish but makes none, and a play that never ran makes no debt. Main 3664 was a story fault: correct the note in 25.5, its last silence was the deck pause and the later deck play never ran.
4. Somebody chose OTHER music, and a timed-out call of ours then landed over it (main and release 1691): the later choice stands. The debt ends as CHOSEN_ELSE, nothing of ours is sent after it. That their music was overwritten is a cost of the late landing; the service doesn't bring back what it didn't start.
5. Section 20's name is drafted (round twenty-one, eight conditions; about 193 of the 194). Not built until the owner has answered.
