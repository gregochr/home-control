> Copy for the parked branch, 30 Dec 2026. The cause examples on v0.6.0 against the new core at b14f647b. Never merged to main. File names it mentions that are not in
> docs/pr-220/ (signoff-220/, triage and audit notes, patches, scripts) were working notes and are not kept here.

# PR 220: the cause examples on v0.6.0 against the new core at b14f647b

30 Dec 2026, by the reviewer. For information; changes no bar.

**How it was done.** v0.6.0: its own `RelayRig` (real queues and supervisor, fake speakers), one script per example, ticked each second; the script is signoff-220/causes-v060-CausesTest.java.txt. New core: the same evenings through its evening player (causes-new-core-Cz.java.txt). "played" = both were run. "seed" = the new core's side is the red seed itself, as my plain version of the example came out right.
**Limits.** The fake speakers do what the script says; they don't sound. One room only on v0.6.0. A timed-out relay load is followed at once by the station's own address on v0.6.0, in the same press.
**Why v0.6.0 is so often quiet:** it never restores a room that was out of reach, nor a press that got no answer. It repairs only what its own relay broke. So it can't play over a stop there, and can't bring music back either.

## Better on v0.6.0: the rewrite's own new faults
| id | v0.6.0 | new core | how known |
|---|---|---|---|
| M2 | nothing sent, silence (back on direct, relay or album) | loads over the stop: on the relay address, and on the album when stop and return share a second. Back on the direct address my version came out right | played |
| M1 | nothing sent, if the press was answered and the speaker connected | loads again over the stop | played (stop's report lost, a read 9 s later) |
| M4 | nothing sent | seed main 2714 loads. My two plain versions came out right | v0.6.0 played, seed |
| A2 | nothing sent | loads. By ear debatable: seed main 820 plays what somebody pressed 578 s before | played, after seed 820; as written it came out right |

M1 has one way in which v0.6.0 does the same: the speaker never connected to the relay, so its 5 s check loads over the stop (played).

## The same
| id | both | how known |
|---|---|---|
| M3, first way | both load the direct address | v0.6.0 played, seed. **Not a fair example**: in main 3994 and release 3883 a person STARTED the room after the silence, so it was playing. A load keeps what they hear |
| M3, second way (paused at the speaker, shutdown) | neither starts it | played: **the new core doesn't go wrong here** |
| A1 | both load the direct address | played. By ear it isn't clearly a fault: the room stands on a dead station |
| A3 | both load at shutdown | played. By ear the music goes on |
| F3 | silence | played |
| F4 | silence in the next run | played |
| F5, stops by itself | silence | played |
| F8 | silence | played |
| F10 | silence | played |
| S20 | silence | played |
| F7, the call never arrived | silence | v0.6.0 played with a time-out, new core played |
| F9 | nothing sent while the station is still served | v0.6.0 played, seed main 1485; my plain version sounded on the new core |

## Worse on v0.6.0, or cured by the new core in the plain form
The seeds are red all the same: they hold something the example leaves out. The examples need that detail to be fair.
| id | v0.6.0 | new core, plain example | how known |
|---|---|---|---|
| F1, both ways | silence: the old load lands and nothing follows | the right station | played |
| F2 | silence: stays paused | the right station | played |
| F5, goes away and comes back stopped | silence | the right station | played |
| F6 | silence | the station | played |
| F7, the call timed out | silence | the station | played |
| R | 6 loads where Play times out; 4 where the address is refused | 5 | played. Not the same count: v0.6.0's first load is its move off the station, then 5 tries |

NT rows have no example.
