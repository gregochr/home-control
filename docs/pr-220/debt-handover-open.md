> Copy for the parked branch, 30 Dec 2026. The open parts of pr220-debt-handover.md only. Superseded where PR-220-HANDOVER.md differs. Never merged to main. File names it mentions that are not in
> docs/pr-220/ (signoff-220/, triage and audit notes, patches, scripts) were working notes and are not kept here.

## builder6 hand-over, 2026-12-30 (stopped clean at fd547142 = origin/wip/relay-debt)

Count: 206 at fd547142, 14 held, against a0d6a229's signed file. JUDGE CHANGED, NOT SIGNED. Nothing signed since c0ee4bc2.
Not signed, for the reviewer: a40535a5 (section 23), b72333d1 (t2, verdict code), dca9f260 and fd547142 (audio and a
shutdown's sound show no movement when not moved since a spell), 727e79b9, 2b6d9539, f7e38042, 8aa417cb.

Paused returns: 17 of the 34 green. Left 17 (traced unless said):
- no Offline told to the core, a blip shorter than the service notices, room back PAUSED: main and release 924, main
  3348, main 1215; release 1358, 1364, 2582, 3774 are probably the same (reviewer: no debt; not traced by me). The text
  says nothing of a blip the service never saw: needs a rule or a name.
- a deck pause pressed after the spell, code right by section 3: release 3608. Diary or a name.
- back PAUSED on another station's direct address, the debt being for the station pressed as the speaker died: release
  2836 ("an address that isn't ours is their choice"). Diary or a name.
- LOADED debt, back PAUSED (release 3118): as the first row.
- the test clock's whole seconds: spell, return and first word in one second, so unseenSinceSpell is false (main 2694).
  Real clocks would not tie. Left.
- not looked at again: main 1775 (GAVE_UP), main 3502 (CHOSEN_ELSE), main and release 3141 (STOPPED on the direct
  address beside a timed-out move), release 3999 (held: a killed run).

Main 2900, into the code: belongs with 3498 / F1. A timed-out press lands (RADIO_RELAY), two reads find the room STOPPED
there and the LOADED debt waits; then a PLAYING report of the restore's address, sent before the landing, COUNTS (News
doubts nothing at our load's own address) and pays the debt; the landing's STOPPED report then reads as a person's. The
text lacks: what a PLAYING report at our load's address means after a newer read found the room elsewhere (proposal:
doubt it until a read says).

Also open from before: main 3460 and 3221 (STATION_FAILED judged on old sound, with A1), section 20's name and the "not
told in time" name, main 1269, the brief's list (M1, M4, A2, M3, R, F2, F10, A1/A3, F1, F4, F7, F5/F6/F3/F9/F8,
builder5 items 5, 7-10). 

## For the wiring (collected from earlier hand-overs)

- On the real service, without sleeps: hold a decision open, accept a pause, show nothing is sent after it.
- The reviewer's tests for C, W, H and 450; sends are in the memory also while a call hangs.
- The service's own events are told inside the coordinator's lock, through no queue (the stories will count on it).
- `replacedNothing` only for SET_URI.

- A gap's full read is folded as a READ stamped when it begins; the relay's evidence is per connection, with a test
  (Station keeps one lastAudioAt for the whole station).
- `Restore.decide` takes `heirKnown` (from the topology at the time of asking); at shutdown with none known the later
  rows answer, so the shell must still ask.
- RelayObserver uses room.media both for what a report names itself and for the last known address; Observation.named
  needs the two told apart. QuietSwap and OtherPlayed carry no address; give them one.

## Unsolved seeds that turned green only by a reshuffle (reviewer, f60bebd7): trace them, or hold them as evenings
main 489, 1497, 1724, 2267 (cure signed: `knownAt` from the book), 2846, 2996, 3588, 3612. To see them: keep the draws SoundBegins and Judged took from TELLING and throw them away (main 126 instead of 123).

