> Copy for the parked branch, 30 Dec 2026. The independent reference model on wip/relay-model (pr220-model-handover.md). Never merged to main. File names it mentions that are not in
> docs/pr-220/ (signoff-220/, triage and audit notes, patches, scripts) were working notes and are not kept here.

# PR 220 relay model: handover (29 Dec, fourth)

**Where:** `wip/relay-model` at c3e2e718 (pushed), with `wip/relay-debt` merged (4c0128e1 and 1ad36026 in it).
137 evenings heard alike. 4,000 random evenings, both targeted runs and section 12: nothing unexcused. Excuse counts
are pinned as upper bounds in `DiaryRandomTest`. `RelayModelTest` still red at 14, 19, 36 (today's service).

**Checkstyle** fails only in two merged files that are not the model's: `command/RandomStoryTest.java:100`
(line of 125) and `evening/Evenings.java` (503 lines).

**Close to limits:** `RandomEvenings` is at 500 lines; new scripted draws go in `Scenes`.

**Not done:** plugging `Diary` into `Sim` once the core is wired; step 5 and the fault table (not asked).

---

# PR 220 relay model: handover (29 Dec, third)

**Where:** `wip/relay-model` at 670b0e9c (pushed). Stages 1 (ideal side), 2 and 3 are built. Test code only. 130 evenings heard alike.

**New files** (in `.../sonos/model/`): `Diary` + `DiaryPage` (section 11's four checks, told only facts, knows no
service: this is what plugs into `Sim` once the core is wired), `EveningDiary` (feeds it from an evening's steps),
`RandomEvenings` (evenings drawn as they go), `Scenes` (section 13's two targeted runs, the quiet spell),
`Watcher`, `DiaryRandomTest` (checks, targeted runs, five broken rules), `SeenAlikeTest` (section 12).

**Red on purpose, waiting for the text** (nothing excused for them):
1. A stop while a cause of ours is pending, after its judgement: section 3's exceptions against check 2.
   AFTER_QUIET seeds 524, 743, 2650, 3028, 3136, 3954, 3974 (4,000 main run; 524 also in the old-call run).
2. A shutdown that could not give what was owed (speaker out of reach, send failed): the memory goes, check 4 asks
   for the music. FORGOTTEN seeds 351, 582, 942, 1077, 1628, 1632, 2144, 2759.
3. Section 2's "further needs" holds for reads only: against section 12 (SeenAlikeTest seeds 293, 366) and check 2
   (station-stopping targeted run, seed 194).
`RelayModelTest` red at 14, 19, 36 (today's service), as accepted.

**Not done**
- The diary over `Sim` (ruled: not until the core is wired). Hooks: `Sim.meant` (pressed), `Sim.sent` (ran),
  `Household.appStop/appPaused` (acted), `appStarted`, `ModelTransport.load` when `reloading && play`,
  `LateLoads.lands`, `Groups.join/leave`, `Sim.restart`, sound from `Sim.pass`.
- No name for section 11's "dead station after a press whose quickStop is used up", and no rule of its own for
  section 3's "quickStop only for a debt with its own press": no random evening draws `DEAD_STANDS`, so neither is
  reached; only N3 and N4 play it.
- Excuse counts are printed, not pinned: a count that jumps does not fail the run (only the 5 in 100 does).
- Step 5 and the fault table, as before.

**Run** (from the worktree root, through `$S/heavy.sh`): `./mvnw -B -o -q -pl sonos-service -am test-compile
surefire:test -Djacoco.skip -Dcheckstyle.skip -Dspotbugs.skip -Dsurefire.failIfNoSpecifiedTests=false -Dtest=...`;
`-Drelay.diary.seeds=4000`, `-Drelay.diary.show=12,13` (with `-Drelay.diary.script=old|stopping`).

---

## Earlier handover (second), for the parts above that it still explains

# PR 220 relay model: handover (29 Dec, second)

**Where:** `wip/relay-model` at d1c7fbf0 (pushed). Test code only, `sonos-service/src/test/java/org/gregochr/home/sonos/model/`. It has
wip/relay-debt up to 72428230 merged. Never read the builder's `Restore`, `RoomFacts`, their tests or
`pr220-core-review.md`. Rules: `pr220-decide-v3.md`, edited often: re-read the section before changing a rule.

**Two halves**
- Random runs: the REAL (old) service over a simulated household. `Scenario` (every 8th seed `LongScenarios`), `Sim`,
  `World.draws(purpose, room)` (a sequence per purpose), `LateLoads`, `Truth`/`Ledger`/`Room`, `Judge`.
- Evenings against the rules ALONE: `EveningPlayer`, `EveningPresses`, `Stage`, `IdealService`. All 117 heard alike
  (`EveningRulesTest` asserts the count; raise it when evenings come).

**Fixed suite now:** 22 tests, only `RelayModelTest` red (today's service, seeds 14, 19, 36).
`RelayModelFaultsTest` 12 stories (each shown red with its fault, green without), `ScenarioDigestTest` (edit on purpose),
`RelayModelRepeatTest`, `RelayModelReachTest`, `TruthTest`, `ModelEveningsTest`.

**Run:** `bash $S/heavy.sh ./mvnw -B -o -q -pl sonos-service -am test-compile surefire:test -Djacoco.skip
-Dcheckstyle.skip -Dspotbugs.skip -Dsurefire.failIfNoSpecifiedTests=false -Dtest=...` from the worktree ROOT
(checkstyle: `checkstyle:check@validate`). S is a temporary folder that is gone:
`check.sh` (fixed suite), `verify.sh` (stories under each fault), `inject.py` (faults by name), `seeds2.sh`
(4000-seed probe; modifies main while it runs, then restores), `delays.sh` + `mk.py` (find pin seeds).

**Still to do, in this order**
1. Section 11 diary, FOUR checks, judged from what happened, not from `Truth`. Draft of three:
   `pr220-model-diary-draft.java.txt` (beside this file). To add: start of our station in app/speaker and a new run
   hearing PLAYING/TRANSITIONING count for check 1; one more restore at shutdown; check 4 (210 s, or 60 s plus opening
   when nothing was tried). Hooks: `Sim.meant` (pressed), `Sim.sent` (ran), `Household.appStop/appPaused` (acted),
   `appStarted`, `ModelTransport.load` when `reloading && play`, `LateLoads.lands`, `Groups.join/leave`, `Sim.restart`,
   observe sound from `Sim.pass`'s callback; reports and reads as "seen". Keep its verdicts OUT of `world.broken` until
   the core is wired (stories assert that is empty); unit-test each check red in a `DiaryTest`. Excuses by name, one
   verdict each, about 2 in 100 runs each and 5 in 100 in all, asserted. Sim's end-of-run check stays beside check 4.
2. Section 13: targeted run (a timed-out call lands after a newer load was answered), own excuse rate.
3. Section 12: a story with a report lost and a read in its place is judged alike.
4. Step 5: evenings against the real service (not in the fixed suite until the core is wired).
5. When wired: put back the fault table and measure once (4000 seeds; aim ~10+ seeds a fault, by scenarios, never by
   making a case rarer), and the old-load-after-quiet-swap fault must be found by check 1.

**To prove again on the new core** (no proof now)
- A pause the speaker never got must suspend, not end, what is owed (evenings K2, 5). The old story (seed 3664) told
  nothing after the draws were split and was removed; 0 of 4000 seeds find the fault.
- Stand-ins called weak: silent load then app play, swap start unseen, swap start taken as our load. The random runs
  do not reach the first two reliably ("not reached by the random runs"; evenings Y1 to Y4 cover by name).
- 28280aba, 82768605 and the other stories guard old code: re-pin or restate for the core.

**Traps**
- A new draw in one `draws` purpose moves every seed using it: repeat test cannot see it, digest sees only the generator.
- Never loosen a rule to pass a seed. An evening heard differently: report it, change nothing until answered.
- An enum value added to `Evening` breaks the model's switches at compile time: merge, then run before claiming anything.

## Text changed after c3e2e718 (to follow in the ideal service, Diary and evenings before step 5)
- Sections 1, 2 and 11: a restore's own landing is no LAST ALIVE and gives no new age; a new age counts as tries the restores sent since the new madeAt, not 0. Look first whether the ideal service or Diary counted them, and why check 3 was clean.
- Never reached in any model run: a call landing over 10 min after its send. Reach it.
- Section 3 and row 16: back from out of reach, a stop on an address that is NOT ours, seen playing there since, is a person's (evenings R1 to R5). Section 11: a spell counts as a failure of ours until sound, on our address only; a lost act replaced before any read is named.
- Section 1: what a LANDING is (a state already there is none). Section 4: an heir's first word as a leader is no change; intents belong to every room of the group, debt or none. Evenings T1 to T4.
- Section 10: a LEAVE holds only for the debt it was decided on. Section 14: outside and inside delays are drawn apart. Evenings S1 and S2.
- Section 3, last item: a report that may be old news (30 s after a send) only asks for a read. Evenings V1 to V6.
- Section 3 and row 20: back from out of reach, a PAUSED on our address that nobody saw come is no person's pause. Evenings PB1 to PB6.
- Section 3: the replaced address needs PLAYING since the spell; the doubt about old news ends by SEQ. Section 11, check 2: never over what someone chose. Section 17. Evenings CH1 to CH4.
- Section 3: a load that replaced nothing starts no doubt. Evenings CH5 to CH8; V2 told with its own report lost.
- Rows 15 and 20, section 1 (unanswered per call), section 3 (old news per report, after a landing and after our pause), section 18. Evenings TR1 to TR6.
- Sections 10 and 14: an accepted press is in the memory at once. Evenings TR7 and TR8.
- Sections 2 (reached), 4 (intent of a member), 14 (what has no delay), 17 (one minute). Evening TR9. The model's stories may lack the 60 s speaker check too.
- Section 2 (our pause makes a room quiet, no debt at a spell; when a spell ends), section 3 (a), section 11 check 1, sections 14, 17, 18. Evenings TR10 and TR11.
- Section 3 (a) seen PLAYING, section 4 (Inherit says the heir leads), row 7 (no heir known), section 13 (inside run), section 18 (late pause). Evening TR12.
- Section 14 (end): a lost report leaves a gap in SEQ, the next event becomes a read. Evenings GP1 to GP3. The model's stories need it too.
- Section 14: what a gap's read finds is judged as a report's change, dated by the thrown-away event. Evenings GP4 to GP6; GP1 reworded.
- Section 3: a doubted report still shows that the room moved. Evening GP7.
- Section 3 (what shows movement, audio too), section 14 (dating), section 18 (full read after a spell, the 1549 name). Evenings GP8 and GP9.
- Section 18: when a speaker is checked (10 s for 2 min around a spell), audio evidence per connection.
- Section 3 (a): a PAUSED on the replaced address is a person's, dated just before the load. Evenings GP10 and GP11.
- Section 19: withdrawn, the service never pauses by itself. Evenings GP10 to GP10c.
- Section 20: back TRANSITIONING on the replaced address, then STOPPED: a person's, unless there is evidence of failure. Evenings CH1 (now silence), CH9b.
- Section 2 (what doesn't restart the count), 3 (doubted movement, its limits), 18 (last told, a new run starts offline). Evenings CH11, CH12.
- Section 21: a leader's STOPPED before its leaving is the whole group's, unless the heir is seen playing. Evenings UG1 to UG3.
- Section 21, rule 4: the heir of a group that was moving, read STOPPED: the group was stopped. Evenings UG4, UG5.
- Section 21, rule 1: a pair that splits, the other room's read says who left. Evenings UG6, UG7.
- Sections 22 and 23: names gone, the stop after a dropout. Evenings DS1 to DS3.
- Section 24: a PLAYING told after a newer read is doubted. Evenings LP1, LP2.
- Section 25: since when a member was seen moving; a failed read as a spell; section 20 open again.
- Section 25.5: withdrawn; a deck pause stands. Evening BP1.
