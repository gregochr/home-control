> Copy for the parked branch, 30 Dec 2026. The acceptance evenings (pr220-evenings.md); all made up. Never merged to main. File names it mentions that are not in
> docs/pr-220/ (signoff-220/, triage and audit notes, patches, scripts) were working notes and are not kept here.

# PR 220: the acceptance evenings (29 Dec; from the review "what people hear")

Each is one named test: a script of what happens, minute by minute, and what is heard at the end, written ONCE as data and played
twice: against the decision function with its records, and against the reference model. Expected = what is heard, never a row number.
"FAILS v1" = must be red against version 1 of the table, for the reason given; green against the corrected one. The others stay green on both.

## Wrong on version 1
| Id | Evening | Heard should be | v1 says |
|---|---|---|---|
| A | radio replaces an album, load answered, PLAYING not yet seen; the album picked again in the app | the album, untouched | radio loaded over it |
| B | a favourite over an album through the relay, load times out; the same station started in the app at its own address | left alone | restarted |
| C | relay, sounding for hours; the station dies on us | its own address, before the buffer is empty | PAID by hours-old audio, silence |
| D1 | The portable speaker out of reach 3 min, back STOPPED; the first read falls in a wait (play pressed 5 s before) | music, once | the second read: "stopped by a person" |
| D2 | same, back after 20 s; the first restore's send fails | music, once | silence |
| E1 | shutdown, room sounding on the relay | plays on, own address | nothing owed, swap without Play: silence |
| E2 | shutdown, room owed, not yet due | music now | WAIT, and no later tick |
| F | room sounding directly, moved to the relay; the speaker connects; stop in the app before PLAYING of the new load; only a read shows it | silence | restarted |
| G1 | owed room's leader leaves the group, shows another address; the others keep the music | music once, with the new leader | the debt ends |
| G2 | owed room's leader leaves, STOPPED, still showing our address | the leaver stays silent; the group has music once | the leaver starts by itself |

## Right on version 1, and to stay so
1. pause on the deck that ran, then: listener lost / station dies / release -> silent
2. pause in the app; pause on the speaker -> silent
3. stop in the app, and on the speaker, after the music was heard, reported -> silent
4. quick stop at 20 s after a press never seen playing -> music, once; a second stop -> silent; at 31 s -> silent
5. offline while playing, pause then play, both refused, back at 3 min -> music, once
6. same, play then pause -> silent
7. offline while silent, play refused -> silent
8. another station in the app while owed -> left alone; an album; line-in; TV (four tests), each with its report lost
9. the same station in the app after an answered relay load -> left alone
10. A portable speaker away 20 s, and 3 min, back PLAYING with audio -> no load
11. A portable speaker away 11 min, back STOPPED -> silent
12. a station that never recovers -> five tries, then quiet, one warning
13. another room joins an owed leader that still leads -> music once, for the group
14. release with the room paused; with it stopped -> silent, no Play
15. a new run first hears STOPPED; PAUSED -> silent, no Play
16. pause on the deck between the read and the send -> silent

## Added from the second review (order and time). FAILS v1 all; green on version 2
| Id | Evening | Heard should be |
|---|---|---|
| H1 | relay, fine for an hour, listener lost, still says PLAYING | music, once |
| H2 | same, then STOPPED, our relay had dropped the listener as stuck | music, once |
| H3 | same, but the speaker closed the connection itself and reads STOPPED (report lost) | silence |
| I | F on the relay, F pressed again, the old connection gets one more buffer, the new load fails | music, after a restore |
| J | album replaced by F (answered); the album chosen again and PAUSED | the album, paused, and its own play works at once |
| K1 | the deck's toggle waits in the queue (shown playing), the speaker stops, the toggle runs as Play | music |
| K2 | pause refused with 429 while owed, speaker never away; then play | music |
| L | leader A owed, taken out of the group, reads empty; B leads, STOPPED on our address | B has music, once; A silent |
| M1 | room STOPPED on our served relay address, play pressed, the speaker never connects | music from the station's own address |
| M2 | play pressed at 9:55 of an open debt and it ran, no sound | still tried after 10:00 |
| M3 | room PAUSED on our address, play pressed, that call times out | not silenced by the old PAUSED; music |
| N | failed station whose address the speaker refuses for 10 minutes | quiet from then on, no new round |
| O | station loaded directly, plays at 3 s, stopped in the app at 4 s, report lost | silence |
| P | play pressed while the decision's read is out, the read finds STOPPED by a person earlier | music |
| Q | the speaker connects between the read and the send | no second load |
| R1 | a move times out, plays on, the address lands 2 min later and stops it | music, once |
| R2 | a direct load times out, a relay load is answered, then the direct one lands | it plays on, or music once; never silence |
| S | the speaker can't reach our relay, the person pauses, plays an hour later | music |
| T | a slow station, 25 s to open, loaded directly | sounds at 25 s, not restarted |
| U | The portable speaker switched off and on, reads an empty address | music, once (assumed; for the real-speaker list) |
| V | release 3 s after a play | music |

## Added from the recheck of version 2. Say in the test which draft each fails (1, 2 or both)
| Id | Evening | Heard should be |
|---|---|---|
| W1 | play pressed in a room that sounds on the relay; the speaker keeps its connection | untouched |
| W2 | release begins; stop in the app before the hand-back; report heard, and report lost | silence |
| W3 | a restore times out; the speaker still says PLAYING our relay address, nobody connected | tried again when due |
| W4 | stop in the app while a restore is still opening | silence, no further try |
| W5 | The portable speaker away 11 min, back PLAYING; an hour later a release, or another drop | the usual protection |
| W6 | favourite pressed on a speaker with an empty address, the load times out and never lands | music |
| W7 | the same portable speaker drops off twice in an evening | music back both times |
| W8 | The portable speaker back: TRANSITIONING on the dead connection, then STOPPED | music, once |
| W9 | album replaced by a load that timed out, plays on; paused in the app 4 s later | silence, and the album still loaded |
| W10 | as W9, then the portable speaker drops off and returns empty | the radio doesn't start |
| W11 | the station is judged failed at every tick, each restore refused | the growing waits kept, 5 tries |
| W12 | a move times out at 0:00, asleep; a new move answered at 9:57, nobody connects | music, after 10:00 too |
| W13 | the group splits, a pause on the heir, then the debt arrives with an older "music" | silence |
| W14 | a pair splits, both hold our address, STOPPED | the old leader has music, once; the other silent |
| W15 | station fails, comes back and plays an hour, fails again | music both times |
| W16 | sounding room stopped in the app, report lost, then a release | silence |
Made exact: 4 and 12: "never recovers" = the speaker keeps TRANSITIONING or refuses; if it opens and reports STOPPED by itself, quiet after that. G2: a group of three.
I: the old connection has closed by the read at `due`. R2: music once. H2: 3.5's sentence changes.

Made exact, 29 Dec, after version 3 was played: H2: the STOPPED comes in the same second as the drop, before anything is restored; 1 restore.
M2: the play is pressed at 8:15 (495 s after the first, tries still left; they end at 8:35), the station opens after 10:00: music.
Added: | X1 | listener dropped as stuck, restored directly and answered; stopped in the app while it opens | silence, 1 restore |
Added: | X2 | a move times out over a sounding room; play pressed and refused; the old address found STOPPED | music |
Added: | X3 | play pressed, never heard, pressed again; found STOPPED within the 30 s, then again after the restore | music once, then silence |
Added: | X4 | owed (the radio, no sound yet), an album chosen in the app, the album ends by itself 5 min later | the album, then silence, 0 restores after the choice |
Added, for the one old fault the random runs can't reach (a silent load, then a play in the app):
| Y1 | paused in the app; the relay address is swapped without Play; played in the app an hour later | sounds, untouched, 0 restores |
| Y2 | as Y1, then the speaker's connection is lost while it says PLAYING | music, once: the app's play counts as wanted |
| Y3 | as Y1, but a release falls between the swap and the play in the app | sounds, untouched, 0 restores |
| Y4 | as Y1, then stopped in the app 10 s after that play | silence |

Neighbours of four evenings that several rules guard at once, each to hang on ONE rule:
| W2c | release begins; the room, sounding, is stopped in the app; the report is lost; the hand-back's read finds STOPPED | silence (HANDED_BACK's column alone) |
| W9b | an album sounds, a favourite's load times out, the album is STOPPED in the app, report lost, found by the read | silence (row 16 alone: no report, no PAUSED) |
| W10b | as W10, but the radio's debt is still open when the portable speaker returns empty | the radio doesn't start (row 12's conditions alone) |
| W13b | the heir reads STOPPED, a pause pressed on it reached it, then the debt arrives with the older "music" | silence (the merge of intents alone) |

Siblings of X1 (29 Dec). X1 only had a debt with no press behind it, no timed-out call, and a stop whose report arrives:
| X1b | as X1, the restore seen TRANSITIONING, then stopped in the app, report LOST | silence, 1 restore |
| X1c | a favourite pressed, its call times out and lands STOPPED; restored and answered; stopped in the app while it opens, report lost (O-2) | silence, 1 restore |
| X1d | as X1c, report heard | silence, 1 restore |
| X1e | X1b with each other cause of a debt: the station failed, out of reach, left over, a move | silence, 1 restore each |

LAST ALIVE (29 Dec), each with its other side:
| L1 | on the relay, silent for 9 h (nobody connected), the speaker comes back saying PLAYING our address | silence, 0 restores |
| L2 | as L1, but heard until 3 min before | music, 1 restore |
| L3 | a station played DIRECT for 5 h without a word, then the speaker is away for 2 min and comes back STOPPED | music, 1 restore |
| L4 | on the relay for 5 h, audio flowing; the station dies, comes back alive on its own address | music, 1 restore |
| L5 | the room hasn't sounded for 3.5 h, says TRANSITIONING; the service shuts down | silence, 0 restores with Play |
| L6 | heard last at 0; the listener's loss is told at 9 min; the speaker takes no load until 11 min | silence: no load after 10 min |

Dead station and heir (29 Dec):
| N1 | a group's leader goes out of reach while playing and never comes back; the group regroups under another speaker, STOPPED | music at the heir, once, within a minute of the regrouping |
| N2 | as N1, the heir out of reach too, back after 3 min | music once, after the heir's first word |
| N3 | the relay's listener is lost, no press behind it; the station is dead: the restore is answered and the room read STOPPED, never seen moving; the station is back after 60 s | music, by a later try |
| N4 | as N3, the restore seen TRANSITIONING first | silence, 1 restore (can't be told from a person's stop) |

A speaker that dies with our call out (29 Dec):
| Q1 | a quiet portable speaker, a favourite pressed; it dies while the call is out (no answer), back after 2 min holding nothing | the favourite, 1 restore |
| Q2 | as Q1, back after 11 min | silence |
| Q3 | as Q1, paused on the deck meanwhile (503) | silence |
| Q4 | as Q1, back PLAYING something chosen in the app | left alone |
| Q5 | as Q1, but the call was refused at once as offline (never sent), the room quiet before | silence (3.5: a refused play makes no debt) |

Back from out of reach, then stopped (29 Dec):
| R1 | a portable speaker away while the relay played, back PLAYING an album someone chose; the album stopped in the app 5 s later | silence, 0 restores |
| R2 | as R1, the stop's report lost, found by the read | silence, 0 restores |
| R3 | a favourite pressed over an album, the portable speaker dies with the call out; back PLAYING the old album, stopped in the app | silence, 0 restores |
| R4 | as R3, back with the old album STOPPED at its first word | the favourite, 1 restore |
| R5 | back TRANSITIONING on our dead connection, then STOPPED (W8) | music, 1 restore |

Heirs and landings (29 Dec):
| T1 | a pair on the relay loses its leader (left the group, or gone); the heir's first word as a leader is STOPPED | music at the heir, 1 restore |
| T2 | as T1, the heir seen PLAYING as a leader, sounding, then stopped in the app | silence |
| T3 | paused on the deck as a group with nothing owed; the leader leaves; then the heir's listener is lost | silence |
| T4 | a restore times out over a room already STOPPED on that address; a read finds it STOPPED still; the call lands 8 s later | music, by a later try, at most 5 restores |

| S1 | a favourite pressed over an album, the speaker dies; the offline is stamped before the read that finds the old address STOPPED, but told 1 s after LEAVE was answered | the favourite, 1 restore |
| S2 | as S1, the offline stamped AFTER that read | silence |

Old news (29 Dec), each stamped after the new load's answer though it was sent before:
| V1 | favourite A plays on the relay, B pressed; A's PLAYING arrives after B's answer; B never opens | B, by a restore: A's report paid nothing |
| V2 | A plays on the station's own address, moved to the relay; the old address's PLAYING arrives late; the relay load fails | music, 1 restore |
| V3 | A stopped, B pressed and opening; A's STOPPED arrives late | B plays, 0 restores, no silence written |
| V4 | as V3, B really stopped in the app 4 s after it opened, report heard | silence but for the one quickStop |
| V5 | the same favourite pressed twice, PLAYING both times; the first's PLAYING arrives after the second's answer, the second never opens | music, by a restore |
| V6 | as V1, the read fails | B, by a restore |
| V7 | as V3, but A's late STOPPED names no address | B plays, 0 restores (one read) |
| V8 | B pressed over A and opening; within 10 s someone picks C in the app | C left alone, at once, no read needed |
| V9 | B pressed over A and answered, B never opens; someone starts A again in the app 10 s later | A left alone (the read before the restore finds it) |

Back PAUSED (29 Dec). On the real speakers, radio that ended read STOPPED and never PAUSED, and no return from out of
reach was seen PAUSED.
| PB1 | on the relay, sounding; out of reach 2 min; back PAUSED on our address, nothing pressed | music, 1 restore |
| PB2 | as PB1, back after 11 min | silence |
| PB3 | as PB1, paused on the deck while away (503) | silence |
| PB4 | as PB1, back TRANSITIONING, then PLAYING, then PAUSED | silence |
| PB5 | as PB1, back PAUSED on an album | left alone |
| PB6 | as PB1, but STOPPED | music, 1 restore |

After the review (29 Dec):
| CH1 | a favourite pressed over an album as the speaker dies; back TRANSITIONING on the album, then STOPPED | silence, 0 restores (section 20, a limit we chose) |
| CH2 | B pressed over A, B's TRANSITIONING told, then PLAYING, then stopped in the app, all within 30 s (seed 710) | silence, 0 restores |
| CH3 | B pressed over A and playing; an hour later someone goes back to A in the app and stops it | silence, 0 restores |
| CH4 | B owed, someone picks C (ours too) in the app, C never opens | no music of ours |
| CH5 | the same favourite pressed again while it plays on the relay; a listener connects and gets audio, PLAYING told; then stopped in the app, all within 30 s (seed 710) | silence, 0 restores |
| CH6 | as CH5 on the station's OWN address (no listener to go by) | the one quickStop at most, then silence |
| CH7 | play pressed; a restore refused (its address never set); the speaker gives up on the old address 24 s after the press; it takes loads again soon after (seed 2283) | music, by the one quickStop |
| CH8 | as CH7, the speaker stopped 40 s after the press | silence |

After the triage (29 Dec):
| TR1 | on relay A, sounding; a play of B times out, never lands; the relay drops the room's listener; the speaker goes on saying PLAYING on A, nobody connected | B, 1 restore |
| TR2 | as TR1, but a listener of the room is connected to A and gets audio | nothing sent while it sounds |
| TR3 | as TR1, the first restore refused, the next taken | B, 2 restores, and never more than 5 |
| TR4 | paused on the deck, its report lost; then play on the deck, no answer, never lands; the read finds PAUSED | music, 1 restore |
| TR5 | paused on the deck while sounding; STOPPED, TRANSITIONING, PLAYING from before it told late, in a row (seed 495) | silence, 0 restores |
| TR6 | two plays of B without an answer; both land, 20 s apart, the second as a STOPPED on B | music, not a person's stop |
| TR7 | on the relay, sounding; the station fails, a restore is due; a pause is accepted just before that decision, still in the queue behind another call (seed 450) | silence, nothing sent after the pause was accepted |
| TR8 | as TR7, but the pause is accepted just after the restore was sent | the restore may sound; the pause runs next; silence after it |
| TR9 | play pressed, a restore REFUSED AT PLAY (address changed, room stopped), the speaker takes loads again soon after | music, within the 5 tries; the doubt about old news stands (section 3) |
| TR10 | paused on the deck, its report lost; out of reach within a minute; play pressed while away (503); back STOPPED | silence, 0 restores (release 1151) |
| TR11 | A sounding, B pressed as the speaker dies; back PLAYING on A, then paused at the speaker, that report lost, a read finds PAUSED | silence, 0 restores (seed 238) |
| TR12 | two speakers in a group, a debt open; the leader leaves; the heir is told that it leads only 5 s later | music at the heir, 1 restore |
| GP1 | a favourite pressed, loaded and answered; the station can't be opened: STOPPED 6 s after the press, that report LOST; the next event arrives 8 s later: thrown away, a read finds STOPPED, 14 s after the press (quickStop) | music, 1 restore |
| GP2 | paused at the speaker, that report lost; the next event arrives: a read finds PAUSED | silence, 0 restores |
| GP3 | as GP2, but the read fails and nothing more is told | the 60 s check finds PAUSED; silence |
| GP4 | on the relay, HEARD; stopped at the speaker, that report is the one THROWN AWAY behind a gap (an earlier one was lost); the read finds STOPPED; then the listener's loss is told, 30 s later | silence, 0 restores |
| GP5 | as GP4 with PAUSED | silence, 0 restores |
| GP6 | as GP4, but a favourite was pressed 5 s after the thrown-away report arrived and before the read; its load gets no answer and never lands | the favourite, 1 restore |
| GP7 | back from a spell on our address; our load goes out; a PLAYING without an address is told within 30 s (doubted); then paused at the speaker, a read finds PAUSED (seed 1224) | silence, 0 further restores |
| GP8 | back from a spell on the relay; a NEW connection gets our audio, then closes, no report told; a read finds PAUSED | silence, 0 restores |
| GP9 | as GP8, but only the OLD connection had audio written to it | music, 1 restore |
| GP10 | back from a spell PLAYING on the relay, then paused at the speaker; a read finds PAUSED first, a restore goes out and PLAYS; then PLAYING and PAUSED on the old address are told, in that order (seed 1224) | plays on (a limit we chose), nothing sent by us; its listener drops later: silence, no restore |
| GP10b | as GP10, but the restore gets no answer and never lands | silence, no restore after the news |
| GP10c | paused at the speaker, not told; then play pressed on the deck, no answer; a restore goes out; then the PAUSED is told | music: the press stands |
| GP11 | A sounding, paused at the speaker, B pressed at once and playing; A's PAUSED told only then | B plays on; B's listener drops: B, 1 restore |
| CH11 | back from a spell PLAYING on the address our load was to replace, told late; then a STOPPED there told, by a person (inside 43) | silence, no further restore |
| CH12 | A sounding, no spell; B pressed; an old PLAYING of A is told late; B's load gets no answer; a read finds A STOPPED from before the press | B, 1 restore |
| UG1 | two rooms on the relay, a debt open; stopped at the speaker; 3 s later the leader leaves; the heir says STOPPED (seed 3823) | silence in both, 0 restores |
| UG2 | as UG1, but nobody pressed stop: the leaver's own STOPPED is told 1 s before its leaving; the heir says PLAYING, nobody connected | the leaver silent; music at the heir, 1 restore |
| UG3 | as UG2, the heir says nothing and a read finds it STOPPED | silence (a limit we chose) |
| UG4 | two rooms playing on the relay, seen moving, a debt open; stopped at the speaker; 3 s later the leader leaves; its STOPPED is told 7 s after the group change; the heir reads STOPPED (seed 3823) | silence in both, 0 restores |
| UG5 | as G2, the group not seen moving since the debt was made; the leaver's STOPPED is told after the group change; the heir reads STOPPED | music at the heir, 1 restore |
| CH9b | as CH1, but our relay judged the station on the old address failed before the STOPPED | music, by the exception of section 3 |
| UG6 | a pair on the relay, a debt open; it splits, both on our address; the leader's STOPPED told in the same second, before the split; the other room is read TRANSITIONING there (seed 1269) | the leader silent; music at the other room, 1 restore at most |
| UG7 | as UG6, the other room reads STOPPED | silence in both |
| DS1 | a debt open; the leader leaves; the heir, never out of reach itself, is stopped while it opens (main 3054) | silence |
| DS2 | a member back from its spell and seen PLAYING; it comes to lead; STOPPED at the speaker | silence |
| DS3 | the leader's stop after a dropout undone once; it leaves; the heir is stopped | silence |
| LP1 | a press timed out, lands later; two reads find the room STOPPED on the relay; then a PLAYING of the restore's address, sent before the landing, is told (main 2900) | music, 1 restore |
| LP2 | as LP1, but the room is really playing there: the read it asks for says so | nothing sent, the debt paid |
| BP1 | stopped at the speaker, then a deck pause, which finds it STOPPED; out of reach; back PLAYING; later a second dropout | nothing sent at either return: the deck pause stands |
