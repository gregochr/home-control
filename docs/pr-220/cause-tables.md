> Copy for the parked branch, 30 Dec 2026. What was left by cause at b14f647b; partly out of date (see the hand-over). Never merged to main. File names it mentions that are not in
> docs/pr-220/ (signoff-220/, triage and audit notes, patches, scripts) were working notes and are not kept here.

# PR 220: what is left, by cause

At b14f647b (wip/relay-debt), count: 172 red (check 1: 20, check 2: 45, check 3: 2, check 4: 105).

## How far to trust this
- All 172 seeds were traced to a log. They were then SORTED BY A SCRIPT on features of the log (how the debt ended,
  what was near it). For each cause I read one or a few example logs, not every seed. So a row's count is "seeds that
  look like this", and a row may hold more than one fault.
- **Proven** (a trial fix turned a seed green): only "section 20's cost". Every other row is **read** from a trace.
- "Why the code does it" was NOT traced into the code for any row but S20. "Size" is my guess from the shape.
- "Text" says whether version 3 already says what should happen: yes, partly, or ? (not checked line by line).

## Check 2: music where silence was wanted (45)

| id | cause | seeds | example | text | size | how known |
|---|---|---|---|---|---|---|
| M2 | back from a spell, a person stops it while it opens (on our address or the old one); no report of it moving is kept, a read finds STOPPED, and we load | 18 | main 3372, main 2119 | yes (a person's) | a rule | read |
| M1 | a person stops it within a short time of a press or restore; the reports arrive together and we restore in the same second | 10 | main 2447, main 273 | partly (quickStop undoes once; these go further or are a second stop: not checked) | unknown | read |
| M3 | silence was asked (deck pause on a quiet room, pause, app stop); later a verdict or a shutdown loads anyway | 10 | main 3994, release 3883 | yes | a rule | read |
| M4 | silence pressed during or just after a spell; a restore still goes out when the speaker is back | 3 | main 2714 | yes | unknown | read |
| NT | not traced | 4 | main 3844, release 2277 | ? | unknown | - |

## Check 1: a load that nothing allowed (20)

| id | cause | seeds | example | text | size | how known |
|---|---|---|---|---|---|---|
| A1 | a verdict (station failed, listener lost) just after a regroup or a return opens a debt and loads | 8 | main 2349, main 1002 | ? | unknown | read |
| A2 | a restore long after the spell, to a speaker that is opening or has just settled | 3 | release 1765, main 820 | ? | unknown | read |
| A3 | the hand-back at shutdown loads where nothing allows it | 3 | release 3432 | ? | unknown | read |
| NT | not traced | 6 | main 1823, release 1535 | ? | unknown | - |

## Check 3: more restores than allowed (2)

| id | cause | seeds | example | text | size | how known |
|---|---|---|---|---|---|---|
| R | a sixth restore after refused or unanswered ones | 2 | main 1471, main 2210 | yes (a spell or a press that reached nothing does not restart the count) | small | read |

## Check 4: music that never comes back (105)

| id | cause | seeds | example | text | size | how known |
|---|---|---|---|---|---|---|
| F1 | a load that got no answer lands later; the STOPPED it leaves ends the debt as if a person's | 16 | inside 310, main 1248 | partly | a rule | read (release 3792 may be S20) |
| F5 | the debt is paid by a moment of sound; the music then dies and nothing brings it back | 13 | release 315, release 3242 | ? | a rule | read |
| F4 | the debt is ended as "something else was chosen" around a shutdown or a move to the direct address | 8 | release 2303, main 1878 | yes (TR6, J, U) | a rule | read |
| F6 | the debt ran out of time while the room played; a later spell or stop finds no debt | 8 | release 1599, main 2251 | ? | unknown | read |
| F7 | "something else was chosen", for a room that only stands stopped on the old music or on nothing | 6 | main 2237, main 1269 | partly | a rule | read |
| F8 | a speaker stops by itself and it is taken as a person's stop | 6 | main 1664 | ? (the story may owe an excuse instead) | unknown | read |
| F10 | a deck pause on a stopped speaker ends the debt; the play-or-pause after it gets no answer | 4 | main 291 | yes (section 2) | small | read |
| F2 | a person pauses, presses play at once; the old PAUSED, seen after the press, wins | 3 | main 699, main 1102 | yes (section 3 (a): the press stands) | small | read |
| F3 | a speaker that settles to STOPPED and empty by itself is taken as chosen or stopped by someone | 4 | main 1249, main 2723 | ? | unknown | read |
| F9 | a station judged "listener lost" and no load follows | 3 | main 1485 | ? | unknown | read |
| S20 | section 20's cost: a person's-looking STOPPED as the old music fails to open. A limit we chose | 3 | main 1404, release 1404, release 3847 | yes | none (name) | **proven** (today's trial). The older trial also turned main 536 and release 3792 green; today's did not |
| NT | not traced | 31 | main 1716, main 2344, release 566 | ? | unknown | - |

The brief's known faults: 291 is F10; TR6 and J, U sit under F4; 1269 is in F7; 2400, 495 and 509 are not red now;
S has no seed I could name here.

## Example evenings (to be played against v0.6.0)

Rooms start as said. "Deck" is a press on the deck, "app" is someone at the speaker or in the Sonos app. A "timed
out" load is one the speaker had not acted on when our call gave up. "Relay" and "direct" are our two addresses for a
station.

**M2 (opening after being away).** 1. Room plays the station. 2. Speaker goes out of reach. 3. 60 s later it is back,
saying TRANSITIONING on the music it had (our direct address, or the album before it). 4. At once someone presses stop
in the app; the speaker says STOPPED; that report is lost or late. 5. A read 12 s later finds STOPPED.
Heard: silence. We send: nothing. Red: a load goes out 6 s later.

**M1 (stop just after a press).** 1. Room plays station A. 2. Deck plays station B; the load is answered. 3. 15 s later
the app presses stop. 4. The reports TRANSITIONING, PLAYING, STOPPED arrive together with the next read, which finds
STOPPED. Heard: silence. Red: B is loaded again in the same second.

**M3 (silence, then a verdict).** 1. A room owes nothing and stands quiet after a deck pause (the pause had nothing to
pause). 2. Much later the relay sees the station fail, or the service shuts down. 3. The speaker is read PLAYING on our
relay address. Heard: what the person last asked for, silence. Red: the station is loaded again.
Second way: the pause is at the speaker, and at shutdown the hand-back loads the direct address over it.

**M4.** 1. Speaker out of reach for some minutes. 2. It comes back STOPPED and empty. 3. Deck pause (or the silence was
pressed while it was away). Heard: silence. Red: a restore goes out at the next read.

**A1.** 1. A pair; one leaves and leads itself, on our relay address. 2. A second later the relay reports the station
failed. 3. Some 10 s later the room is read PLAYING there. Expected: no load by us. Red: we load the direct address.

**A2.** 1. Out of reach a long time. 2. Back, TRANSITIONING on our direct address; 25 s later it settles to STOPPED.
3. One read. Expected by the check: no load, nothing still allows one. Red: we load.

**A3.** 1. We gave a station up (five restores). 2. Hours later the room is playing our relay address. 3. The service
shuts down. Red: the hand-back loads the direct address.

**R.** 1. A speaker refuses our restore every time and stays STOPPED. 2. Restores at 40 s and then 60 s intervals,
with a short spell out of reach between. Expected: five at most. Red: a sixth.

**F1.** 1. Deck plays station A on the relay; the call times out. 2. A second later the speaker is read STOPPED on the
old address; after 5 s we load the direct address; answered. 3. 1 s later the timed-out relay load lands: the speaker
says STOPPED on the relay address. 4. 9 s later it is read STOPPED there. Heard: station A. Red: silence for good.
Second way: between 1 and 3 the deck plays station B (answered); then A's old load lands over it.

**F2.** 1. Room plays station A. 2. App presses pause. 3. 5 s later the deck plays station B; the call times out.
4. A second later a read finds PAUSED on A. Heard: B. Red: silence for good.

**F3.** 1. Deck plays a station; answered or not. 2. The speaker stays TRANSITIONING, then 30 s later settles STOPPED
and empty by itself. 3. Nobody touches it. Heard: the station. Red: silence.

**F4.** 1. Room plays our relay address with a restore still being watched. 2. The service starts to shut down. 3. It
reads the speaker and moves it to the direct address; the speaker ends up STOPPED. 4. The next run.
Heard: the station. Red: silence.

**F5.** 1. A load times out or is slow. 2. A read finds PLAYING once (sometimes the old station). 3. Minutes later the
speaker stops, or goes away and comes back STOPPED. Heard: the station. Red: silence.

**F6.** 1. A spell out of reach leaves a restore owed; the room is soon playing but nothing proves sound. 2. After some
15 minutes the owing lapses. 3. Hours later another spell; it comes back STOPPED on our address. Heard: the station.
Red: silence.

**F7.** 1. Deck plays a favourite "as the speaker dies": it goes out of reach before answering. 2. 9 s later it is back,
STOPPED and empty (or on the old album). Heard: the favourite. Red: silence.

**F8.** 1. A restore is watched; the room plays our direct address. 2. The speaker stops by itself, no one touching it.
3. Read STOPPED. Heard: the station. Red: silence.

**F10.** 1. Deck plays a station; the call times out and the speaker stands STOPPED. 2. 5 s later deck pause.
3. 2 s later the deck's play-or-pause, shown quiet: our plain Play gets no answer. Heard: the station. Red: silence.

**F9.** 1. Someone chooses our station's relay address in the app. 2. It says PLAYING; no audio is taken. 3. 30 s later
the relay says no listener. Heard: the station. Red: no load ever follows.

**S20.** 1. A room plays an album; deck plays a station as the speaker goes away. 2. It comes back TRANSITIONING on the
album, then STOPPED 5 s later, nobody touching it. Heard now: silence (the chosen limit).
