# PR 220: hand-over (parked 30 Dec 2026)

The owner parked PR 220 after the fourth step of review round twenty-one. This is for whoever picks it up later. It is on
`wip/relay-debt` only and never merges to main.

PR 220 is about radio played through our own relay: music must come back when one of our loads, a station or a
speaker's network fails, and must never start in a room that someone silenced or changed.

## Where things are

| Branch | Head | What it is |
|---|---|---|
| `wip/relay-debt` | the hand-over commits, on top of the last code commit `ab8b019c` | THE NEWEST WORK. Go on from here |
| `fix/relay-check-until-playing` | `16074db0` | PR 220's own branch. OLD: do not go on from it (`wip/relay-debt` holds all of it) |
| `wip/relay-model` | `c3e2e718` | an independent reference model (`docs/pr-220/model-handover.md`, written at `d1c7fbf0`, earlier on the same branch) |
| `wip/trial-s20` | `99d6dc27` | trial, not for merge: section 20 answered "nobody's" |
| `wip/trial-transitioning` | `5a7a769c` | trial, not for merge: a superseded variant of 24.1 (206 red, 16 held) |
| `wip/trial-924-whole` | `1c7219a6` | trial, not for merge: a spell only a failed read noticed is owed by the spell. 406 red, worse |
| `wip/trial-924-row16` | `766ccb54` | trial, not for merge: the narrow mend for main 924 (see below), not reviewed |

One more commit was built and withdrawn, and is pushed nowhere: `490bc0a3`, "PLAYING as a spell's first word after a
room stood stopped is a start". It could restore over a deck pause, which the owner has ruled out.

**What the code is.** `Restore.decide` and the room's memory (`RoomFacts`, a fold over stamped events) in
`sonos-service/src/main/java/org/gregochr/home/sonos/command` are pure code. They are NOT wired into the service: the
shell and its callers are still to be written. Full `verify`, JaCoCo, SpotBugs and PIT have not been run on this core.
At parking `main` was one commit ahead of this branch; a merge of it has not been tried.

## The count

Run `bash scripts/count-stories.sh` from the repo root on a clean, committed tree. It is the only source of a number
(about 3 minutes on a 4-core machine; exit 1 means some stories are red). Single runs (`--run`, `--seed`) are "PART".

`scripts/count-stories.signed` is written ONLY by the independent reviewer (by the script's `--sign`), and committed
alone, byte for byte. Files that decide a verdict (the script and its test, Checks, Excuses, Weights, the Diary files,
Act, the Household files, EveningRoom, EveningShell, Book, RandomStoryTest) change in commits of their own, and a count
with such a change is "not signed off" until the reviewer signs. A builder never signs.

- **Signed:** 396 red, 14 of them held, at `6f62d62c`; signed file blob `bc370b28f00399bc21514043e68109401832688a`.
- **Now, at `ab8b019c`, NOT signed:** 399 red, 14 held (checks 19/33/5/328).

| commit | what | red | held | by seed against the one before |
|---|---|---|---|---|
| `47d20c2f` | the signed file | 396 | 14 | |
| `83c88052` | 26.1: a sound in the second of the press is no sound since it | 394 | 12 | main, release 1143 lose an excuse |
| `407c76c2` | 26.2: a denial ends with its call | 395 | 14 | main 3664 green; inside 88, main 1841 newly held |
| `84d8d3b7` | 26.3: the diary (a verdict file) | 395 | 14 | none |
| `ab8b019c` | 26.4: music chosen instead stands over our late landing | 399 | 14 | main 1823 green; main 464, 1012, 1691, release 464, 1691 newly red |

26.2 changed one test's expectation: `PlayingAfterReadTest.anUnsureCallMayLandForTenMinutesFromItsSend` now tells its
report inside the ten minutes (held, as before); told after them it counts at once (section 24.1).

**Faults put in on purpose** (each should turn a run red; `bash docs/pr-220/faults.sh` after a count). The script has no
proof lines, so every count says "proves nothing yet". By hand at `84d8d3b7`: nine of twelve shown. NOT shown:
`stale-leave`, `late-judged`, `offline-dated-late` (one story turns red, not by check 4). The same three were not shown
before 26.3.

## Open, in order

### 1. From round twenty-one
- **The five new check 4 reds (464, 1012, 1691).** PROVEN from the traces and the code: a person picks another station of
  ours in the app, `Household` records `diary.wants(that station)`, our late call overwrites it, and the service is quiet,
  as 26.4 says. The diary does not yet follow 26.4. Proposed, not tried: in `HouseholdWorld.land`, where the landing
  overwrites what somebody chose since the call was sent, the diary stops wanting. Verdict file: own commit, reviewer.
- **26.4 is narrower than its sentence.** Loads are marked only when a debt ends as CHOSEN_ELSE while the room plays or
  opens. A choice made while no debt is open is not covered: the landing still makes a debt. No seed known; no test.
- **26.2's two new held stories** (inside 88, main 1841, "our station failed"): a PLAYING that used to be held now counts,
  so a station judged failed next makes a debt and is restored. Read from the trace of 1841; 88 only in part. For the
  reviewer.
- **25.2's cost:** one failed read and then a real pause at the speaker is undone.

### 2. main and release 924
Paused at return after a press with no answer, noticed only by a failed read. The fold says music, but row 16 of
`decide` leaves it PAUSED because its test asks only for cause OUT_OF_REACH. `wip/trial-924-row16` cures both (at
`88c7cd83`: 396 -> 394, nothing newly red, one unit test file). Traced; not reviewed. The wider mend (`trial-924-whole`)
turns other stories red.

### 3. Names, for the reviewer (ceiling 0 until signed; own commits)
- Section 24.2, "unknowable: paused after a dropout nobody noticed": fits only main 1215 and release 1358.
- Section 20's name, only if the owner answers "quiet" (question 1 below): text and eight conditions in
  `docs/pr-220/audit-open.md`, round twenty-one. About 193 of the 194 stories; the reviewer's trial made 396 about 169.
  The name must then be read against every story it takes.
- "unknowable: stopped as the old music opened, and the opening not told in time" (round sixteen, point 4): main 2119,
  3372, 3827, 395, stale 395, release 1071 (seeds as of round sixteen).

### 4. Paused returns still red
main 1775 (ends GAVE_UP), main 3502 (CHOSEN_ELSE), main and release 3141 (STOPPED on the direct address beside a
timed-out move); release 1364, 2582, 3774 (an Offline WAS told; in 1364 and 3774 it carried no `doing`, so no debt was
made; 1364 looks like code). release 3608 and 2836: the code is right, so the diary or the check is wrong or they need a
name. main 2694: a story fault (spell, return and first word in one whole second); put a second between them and cite it.

### 5. The older list
- main 1269: the heir drops the debt as CHOSEN_ELSE because it still shows the album our load was to replace.
- Where v0.6.0 does better (`causes-vs-v060.md`): M1 (quickStop: one restore or a second?), M4, A2 (judge by ear).
- M3: main 3994 and release 3883 first; a person started the room again, so the check may be wrong.
- R (a sixth restore: main 1471, 2210, main and release 2352, stale 288), F2 (old PAUSED beats a newer press), F10 (main
  291).
- A1 and A3: by ear maybe no fault. Ask before a fix. Also old sound as evidence against a station: main 3460 is no
  longer red, main 3221 still is (check 1); look at A1 with it.
- F1, both ways (main 3619, release 3003), F4, F7.
- F5, F6, F3, F9, F8: trace each into the code and collect what the rules lack, before any fix.
- Then a fresh cause table of everything red (`cause-tables.md` is old, and only S20 in it was proven).
- Then: the shell and its wiring (`debt-handover-open.md`, "For the wiring").

### 6. Owed from the last builder's brief (NOT checked which of these are already in)
- Stories and judging: `Household.person` (a report waits behind the room's earlier ones); a press's `LoadSent` takes what
  it replaced from what the service was last TOLD; the heir becomes known with the `Regrouped` that is told; row 7 closing
  only over an address of ours; the gap's read with its delay and discard rule, its dating and the words of the excuses for
  lost acts (section 14); the late pause's name and 1549's name (section 18), each with its ceiling lowered to the count.
- The INSIDE run aimed again with its six faults and the check each must turn red (sections 13, 16); LEFT_OVER in half of
  the release run's stories (section 18); faults for the other targeted runs.
- A rebooted speaker brings a new subscription; a refusal at PLAY drawn in the stories (TR9); 2267's `knownAt` from the
  book; "back on what is not ours", "ended after a spell" and "chosen does not open" lose their names and check 2 gains its
  clause (section 11); back PAUSED drawn 1 return in 100, with its targeted run (section 17).
- Last: reads that take time; O-4 reached; the second property test made able to fail (O-5) and section 12's property; the
  evenings that prove nothing yet (V1, V3 to V9, CH2, CH3, GP4, GP5, PB2 to PB6, TR5: each needs a fault that turns it
  red); 4,000 and 20,000 stories and all targeted runs clean; core classes at 95% lines and 90% branches.
- Review findings named in that brief, each red first:
  - K-5: the leaver's own stop ends the group's debt.
  - K-7: X times out, an album is pressed, X lands: radio comes, should be silence.
  - O-3: X unanswered, Y answered, X lands stopped, X then played in the app: Y is sent over X. The debt's own address
    counts as ours for STOPPED only; PLAYING there, if it isn't the key's, is CHOSEN_ELSE.
  - O-8: a report flagged "first of a subscription" updates what was said and settled and writes no act.
  - O-9: `restoreUntil` is cleared first, then computed; a join clears it; only the same debt keeps it.
  - O-10: no HANDED_BACK for a resigned room.
  - O-12: the explanation of a play of ours ends at a read that finds the room quiet after the answer, or 30 s after it.
  - O-15: order is by `seq` everywhere, `at` only for durations; equal `at` decides nothing.
  - O-17: the walk checks whose stop it was, "one event, one debt" and "never in two rooms".

### 7. For whoever writes the shell (with `debt-handover-open.md`, "For the wiring")
Report numbers are the mark's seq; press and load numbers are unique and never 0, refused presses too; `pressedAt` is
exactly the press's; every LoadSent gets an Answered and every Waiting(true) a false, exceptions included; PressRan comes
before Waiting(false); Inherit carries the group change's mark, before Left, and the heir is told Regrouped(true); a report
without an address gets the last known one; `relayed` and `direct` go by the debt's key; one lock round telling, for the
household. A judgement's mark is taken when it is told (`since` apart), with a test against the real RelayOutages and
RelayFallbacks; `stale` is logged as a warning.

### 8. The count script cannot release a story like release 3999
Release 3999 is cured, but `--release release:3999` is refused: "it has no excuse that the signed count holds for it". A
held story's excuse is never written to the signed file, so a story that was red WITHOUT an approved excuse can never be
released. Needed, as a verdict-file change: for instance `--release` may approve the one excuse named with it (run:seed
and the text), within its ceiling. No ceilings have been signed: the reviewer's proposal is in round twenty.

## The owner's open questions
1. **Section 20** (`rules.md`): a speaker comes back opening the old music and stops. Nobody's (bring ours) or a person's
   (stay quiet)? In force: QUIET. Counted (`section20-trial.md`): as the code is, 396 red; "nobody's, once, within 30 s"
   300, but 51 stops at the speaker undone. About 190 stories hang on it. v0.6.0 is silent here too.
2. **One stop undone while old sound may play out** (section 23.5): back PLAYING on our relay with no audio going to it,
   one STOPPED after it is treated as nobody's. It is an exception to "a stop after music was seen playing is never
   undone". In force until answered.
3. Should the deck's play-or-pause do nothing when the room was shown playing and has stopped by then (section 10)?
4. May the service ever pause a room by itself (section 19)? Until then: no.

Also open, for a reviewer and not part of PR 220: whether `main` can be released without it. `main` has a change to when
the relay moves a room (#214) that PR 220 was opened to repair after, and nobody has compared `main` with v0.6.0.

## Proven, and only guessed
- Proven (red first, or a trial): each commit in the table above by its tests; the cause of the 464/1012/1691 reds;
  section 20's cost.
- Read from traces, not tried: most causes in `cause-tables.md`; release 1364, 2582, 3774; the H1 to H3 cost.
- Assumed about real speakers, to check on them: a speaker back may still be opening for 1 to 60 s
  (`Weights.BACK_STILL_OPENING_FOR`, no source; section 20 assumes at most 30 s; 27 stories in the main run hang on the
  difference); an heir does not read STOPPED for a moment in a clean hand-over; whether a leaver's STOPPED comes before
  the topology, and what a member that leaves holds; whether the group's ID says who left; whether a late
  SetAVTransportURI shows itself in the events; what makes a radio room read PAUSED; a speaker reachable one way only;
  what a speaker says when its buffer runs empty.

## Read first
The copies are renamed: `rules.md` was `pr220-decide-v3.md`, `evenings.md` was `pr220-evenings.md`, `model-handover.md`
was `pr220-model-handover.md`, `section20-trial.md` was `pr220-section20-trial.md`, `causes-vs-v060.md` was
`pr220-causes-vs-v060.md`, `cause-tables.md` was `pr220-cause-tables.md`, `debt-handover-open.md` and `audit-open.md` are
the open parts of `pr220-debt-handover.md` and `audit-220-signoffs.md`.

1. `CLAUDE.md`, `AGENTS.md` (Sonos, relay).
2. `docs/pr-220/rules.md`: the rules, all of it (sections 3, 11, 18, 20 to 26 are the newest).
3. `docs/pr-220/audit-open.md`: the reviewer's last rounds.
4. This file, then `evenings.md`, `debt-handover-open.md`, `causes-vs-v060.md`, `cause-tables.md`, `section20-trial.md`.
5. The code and its tests in `command/`, and `evening/`.

Tracing a seed: copy `DbgTraceTest.java.txt` into the command test folder as `.java`, log in `HouseholdWorld.arrived`,
run `-Dtest=DbgTraceTest -Ddbg=NONE:1691 -Ddbgdir=<dir>` (aims: NONE, STALE_CALL, RELEASE, SELF_STOP, INSIDE), remove it.
Run all command tests and Checkstyle before a push; only `RandomStoryTest` may be red.

Working rules that held: a commit and a count for each step, red first; no Mockito `any()` or `lenient()`, no sleeps, both
sides of each condition and its boundary; the text of the rules decides, not the code; a new red is traced before anyone
calls it a reshuffle; never loosen a check, add an excuse or raise a ceiling without the owner's side agreeing; no speaker
calls; the repo is public (made-up ids, 192.0.2.x only). `faults.sh` was rewritten for this folder: its patch applies at
`ab8b019c` and its syntax is checked, but it has not been run in this form.

## Not copied here
Earlier review rounds, the triage and core-review notes, older hand-overs and the reviewer's trial patches stayed outside
the repo, as did everything taken from real speakers' logs (only conclusions are here). File names of those notes appear
in the copies.
