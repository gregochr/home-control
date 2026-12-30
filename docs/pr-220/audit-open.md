> Copy for the parked branch, 30 Dec 2026. The independent reviewer's rounds 15 to 21 (audit-220-signoffs.md). Earlier rounds are not kept; what is
> still open from them is in the other files here. Never merged to main. File names it mentions that are not in
> docs/pr-220/ (signoff-220/, triage and audit notes, patches, scripts) were working notes and are not kept here.

# Fifteenth round, 30 Dec 2026

Script rerun by me at b14f647b, tree clean: 172 red (main 76, stale 8, release 82, self 3, inside 3), checks 20/45/2/105. By seed against my 328a5b8f: green inside 25, main 2191 and 3823, release 2191, stale 288; new main 1394, 2349, 2585, 2610, 2911, 3271, release 428, 1269, 2775, 3242, 3271, 3792: the same lists as the builder's. I did not count the commits between.

- **79a2614c: SIGNED.**
- **63df8852 and acd13e1d (stories): SIGNED.** One case they open has no rule, see 4.
- **cc10098c: SIGNED WITH TWO CHANGES** (1 and 2).
- **2847bfe8 and b9d17837 (rule 4): NOT SIGNED** (3).
- **b14f647b (the name): ceiling 0 SIGNED; its conditions are too wide** (5).

**1. Rule 3 never reaches a group that owes nothing.** `inherit` marks the leader's stop as handed down, but the stories and evenings tell an `Inherit` only while a debt is kept. With no debt the heir already has the stop, as its leader's follower, unmarked: a read that finds it PLAYING doesn't clear it. An ordinary ungroup of a playing pair then leaves the heir on "silence", and its next dropout is not repaired. Unit case: press, playing, STOPPED at the leader at 40, leave at 40, heir read PLAYING at 50, spell at 300: no debt.
   Trial (signoff-220/round15-trials.patch): mark it when a follower comes to lead. **172 -> 167**: green main 1394, 2585, 2610, 2911, release 2775, stale 126; red again stale 288 (check 3, red at 328a5b8f too). So these reds are this fault and not the causes they are sorted under. Not measured: whether a heir that never reports is read at all; a handed stop should ask for its read itself, as a doubt does.
**2. Rule 1 breaks if the leaver is told that it leads BEFORE the hand-over.** `after` compares with `regroupedAt`, which that second telling moves. Unit case: leave 60, STOPPED 61, leads 62, hand-over 63: the heir is silenced; without the 62 it is not. Keep the time of the leaving by itself.
**3. Rule 4 silences rooms nobody stopped, beyond its named cost: yes.** `leftMoving` is cleared only by a read that says, so it outlives everything that makes the heir's quiet explicable. Unit cases, all ending in SILENCE:
   - a press on the heir AFTER the leave (or between the leave and the hand-over), first read STOPPED while it opens: a fresh press is lost. The worst.
   - a spell of the heir after the leave, or the heir away while it happens; back STOPPED. The rule says "no spell since", the code asks only about the leader's, before.
   - a restore of ours to the heir, first read STOPPED.
   - the LEAVER keeps its own `leftMoving`: pressed 80 minutes later, first read STOPPED, silenced.
   - the leader was last heard on an ALBUM with the debt still open: `leaving` doesn't ask what was moving.
   Needed: it ends with any press, start, load or Play of ours, or spell, at the heir; it goes from the leaver at the hand-over and when it leads again; `leaving` asks for the debt's music. Text of rule 4 to say the same: "no press, load or spell between the leave and that read". The stories show none of this (rule 4 changed one seed, 3823): it proves nothing yet.
**4. A pair that splits where both hold our address.** Section 4 leaves the debt with the leaver, rule 1 lets the leave's own STOPPED silence the leaver: the debt is then nobody's (release 1269, read from its trace, not tried). Text needed. My proposal: there the leave's own STOPPED ends nothing.
**5. The name.** Used 0 times in 9,200 stories: ceiling 0 stays. It doesn't cover exactly the cost: `moved` excuses ANY silence at the heir of a sounding group, and the world never makes an heir that reads STOPPED for a moment. Wanted: for rule 2, the STOPPED was stamped before the group change, a debt was open, and the heir was not playing. For rule 4, the first read after the leave found the heir STOPPED or PAUSED on that music, nobody having stopped it, and no press, load or spell between. A stop that the heir's PLAYING later disproves is no limit: that is 1, and stays red.
**UG1 to UG5 as unit tests: good enough for now**, with the cases of 1 to 3 added. LATE_REPORT before LEAVE_GROUP can say it in an evening, but my own quick one sounded right, so I haven't shown that it reaches rule 2.

**Section 20's name (check 4), its conditions.** All of: a debt was open and the speaker came back from a spell TRANSITIONING on the address our load was to REPLACE, not on the load's own; the service was told or read that; the WORLD ended the opening (it failed by itself), with no act of a person since the return; no PLAYING and no sound in between; the service was told or read the STOPPED, and ended the debt as SILENCED; the relay had not judged the station failed (then the exception applies, and red stands). This room, or an heir that took the debt after it; one silence; until the next press, start or sound. Never in check 2. Ceiling 0 until the count; I expect main 1404, release 1404 and release 3847, and any other is to be read.


# Sixteenth round, 30 Dec 2026

Script rerun by me at 5d39674e, tree clean: 183 red (main 80, stale 8, release 87, self 4, inside 4), checks 19/33/5/126. Against b14f647b by seed: 19 green, 30 new (20 distinct seeds, some red in several runs), main and release 2352 now red for check 3 at 10837 instead of check 2. Not counted between: 191 and 188 are the builder's.

- **a4687710: SIGNED**, with the cost it names.
- **70f8581a, 857df19e, 92a0c5d9: SIGNED.** See 1.
- **7d46d16d, 8e29c974, 5d39674e: SIGNED, and with them cc10098c, 2847bfe8 and b9d17837.** My unit cases of round fifteen, run again, come out right.
- **Correction to round fifteen, point 3:** the case of the leaver pressed 80 minutes later was not rule 4's. The same press gives the same without any leaving: it is an ordinary quick stop, and the debt stays. Clearing `leftMoving` there is right all the same.

**1. Row 16 and quickStop.** Own music (unit cases): a press whose own load opens and dies is loaded again, answered or out of reach. That stands.
   The builder's claim holds for main/release 1498 and main 1686: the last stop is on the replaced address. But in all three a DECK PLAY was pressed after the return, while just that music opened, 2 s and 30 s before it died. It is the press's own music in that sense, and it gets no second go.
   Trial: quickStop kept where the press came after the first word since the spell: 183 -> 184, main and release 1498 green, main 476, 2296 and release 2296 red with music over a stop. So the code's choice is right, and those are section 20's cost.
   **Main 3498 is NOT on the replaced address.** The debt is LOADED, the restore opened on the station's own address and played; then the timed-out relay load landed and the room stands on the RELAY address, which is the press's own. After the gap's read (STOPPED), a late PLAYING sent 5 s before it was told. It belongs to F1, not to section 20.
**2. Section 20's name over the new reds.** By their traces these fit my conditions: main 239, 636, 893, 1072, 1595, 3632, release 674, 1031, 1034, 1527, 1637, 3400 (239, 1595 and 3632 in their other runs too). Release 1758 fits if the TRANSITIONING was told. Main 1498 and 1686 fit if a deck play of that very music since the return is allowed: I agree to that. **They don't fit, and stay red until read:** main 322, 1013, 1372 (the speaker came back PLAYING, not opening), main 3498, stale 288, main/release 2352.

**3. The pair split: the name is REFUSED. The premise doesn't hold.**
   - The topology as we parse it: right, it doesn't say. `Group` keeps coordinator and members only. The XML also has a group `ID`, which the parser drops. Whether it stays with the group that goes on is for the real speakers.
   - An ungroup of our own: it says which room was sent away. Rule 1 has it, `Regrouped` doesn't carry it.
   - **The other room says it.** The playback goes with whoever leads on. If the former MEMBER holds the address the group held, and opens or plays it, the LEADER left. In release 1269 it is told at once: room 2 TRANSITIONING on the group's address in the second of the split, PLAYING 3 s later. The proposed condition "the other room was not read playing" would not have excused 1269 fairly either: the station was sounding in room 2.
   **1269 is a fault of the STORY:** `leave` hands the opening on to the heir, but the diary moves the wish only if the leader was already SOUNDING. Trial (`sounded` also when the leaver was opening): **183 -> 177**, green main 2172, 2833, release 1269, 167, 1673, 2680; nothing new. Build that as a story commit; I sign it as tried.
   **What the code should do:** at such a split the debt goes to the former member if a read begun after the split finds it opening or playing at the address the group held; the leader's STOPPED is then its own. Otherwise it stays with the leader, whose STOPPED is a person's, as section 21 has it now. Not tried. No narrower name is needed: no seed is left for one.
   For the real speakers: what does a member that leaves hold? The reasoning above needs that it is not the group's address.

**4. The six of M2: the service can't know in time.** In main 2119, 3372, 395, stale 395 and release 1071 both reports, TRANSITIONING and STOPPED, are still on their way when the restore goes out; every check and read since finds STOPPED. In main 3827 the first is lost and the second shows a gap: its read finds STOPPED. A gap says that something was missed, not what. (Five were traced event by event; stale 395 by its log only.)
   Name, check 2 only: **"unknowable: stopped as the old music opened, and the opening not told in time"**. It is no limit we chose. Conditions, all: the debt was OUT_OF_REACH or its load unanswered at the spell; the speaker came back TRANSITIONING on the address the load was to replace; a person's STOP (not a pause) after that return; up to the restore the memory was told nothing of that opening, by report, check or gap's read, and nothing of a PLAYING; the last thing told or read before the restore was STOPPED there; no silence was pressed on the deck since the debt's press. It covers the FIRST restore after that return only: a second one is red, and so is one sent after the opening was told. Ceiling 0 until the count, then at most main 8, stale 2, release 8, self 2, inside 2.


# Seventeenth round, 30 Dec 2026

Counts rerun by me, tree clean: cb5970eb 183 with 3 held; ee3bea9a 181 with 7 held (174 really red: 19/33/5/117). Script tests at cb5970eb: 223 passed. Patches and tools: signoff-220/round17.

- **cb5970eb (count script): NOT SIGNED YET.** Two changes, see 1. 183 at 5d39674e stays the number to quote.
- **79938f21, 60db45a0 (section 21's name): NOT SIGNED.** None of its three seeds is a leader's stop, see 2. Ceiling stays 0.
- **ee3bea9a (the wish of a leader still opening): SIGNED**, as tried in round sixteen. Really green: main 2833, release 167, 1269, 1673.
- **"asked no more: the speaker came back paused": the name goes.** No ceiling. See 3.

**1. The script.** The 120 ceilings in the signed file are exactly those of my own run at 5d39674e; its other lines are unchanged since 6d03ced3, whose 4,828 red and excused lines are the same as my run's.
   Attacks, on a scratch repo with my real results of 5d39674e, no Maven:
   | Attack | Total | Shown? |
   |---|---|---|
   | an excuse renamed, its ceiling line too | 2765 | yes, held |
   | an approved name takes 130 red stories it wasn't signed for | 183 | yes, held |
   | a signed ceiling line missing, or raised in the signed file only | 183 | missing: named; raised: NOT named, harmless (the lower one counts) |
   | a story dropped | no count | yes |
   | **a red story that also has an approved excuse, that excuse widened over the red** | **130** | **NO: "newly excused 0", listed as green like a cure** |
   | **a check weakened: 30 reds go without any excuse** | **153** | only as "green", like a cure |
   | **the three held, then the signed file written from that run** | **180** | **NO** |
   | reds hidden and the signed file edited to match | 142 | NO |
   | the signed file names a commit that doesn't exist | 183 | NO |
   53 of the 183 red stories already have a signed excuse, so the first bold line can take 53.
   A story played short: not tried; the script can't see it, as with a weakened check.
   Wanted before I sign:
   a. An approval counts for a story only while the signed file does NOT also list it red. Tried (hold-red-and-excused.patch): that attack gives 183 with 53 held. Cost: a real cure of such a story is held until the next sign-off. A test for it.
   b. The signed commit must exist and be an ancestor (else no count), and the script prints every file changed since it that decides a verdict (section 16's list, the script and the signed file). If there is one, the line of the total itself says "JUDGE CHANGED, NOT SIGNED" and the greens are "green, not signed".
   c. The signed file is written by the script only: a held story stays a `red` line with its old check, and its unapproved excuse isn't written.
   d. A signed ceiling that differs from the code's in either direction is named.
   An edited signed file or script can't be shown by the script itself, since whoever edits one can edit the other. What shows it is a record outside the branch: I write the git blob ids here at each sign-off, and whoever quotes a number compares them with `git rev-parse <commit>:<path>`. The script should print both ids. Now, for information and NOT as a signature: cb5970eb count-stories.sh 5d802c8b, count-stories.signed 2b3387ed. This record is only as safe as this notes file.
   Left as a known limit: a name counts once per story, so a second fault in a story under a name already approved there doesn't show.

**2. Section 21's name.** No story plays differently: I compared all 9,200 stories, trace by trace, and the full set of told and sent events, 5d39674e against both commits. No line lost or changed; only stories that were red and are now excused go on longer.
   The deciding trial: the leaver's early STOPPED left out in just those three leavings. All three stay red at the same second, so the name covers something else each time.
   - main 1269: the heir gets the debt (Inherit) and gives it up 10 s later as CHOSEN_ELSE, because it still shows the ALBUM the load was to replace. RED. It reads like a fault of the code (what the load replaced isn't someone's choice); not tried.
   - main 2186: the debt had ended 196 s before the leaving (SILENCED at 42, back PAUSED). RED, and "stops by itself" is not right either: that excuse belongs to a later stretch. A fault of the DIARY: a member keeps the wish it copied when joining, though the group's wish has ended since. Trial (at a leaving the heir takes the group's wish as it is, one-wish part of r17.patch): 2186 loses the name and isn't red, nothing else changes in 9,200 stories. But it is red for its own reason at second 105 once 3 is done.
   - release 1894: no debt was open; the heir was out of reach over the leaving and came back EMPTY. RED.
   So the conditions in code lack: a debt open in the service at the leaver; the service ending it BECAUSE of that STOPPED; for rule 4 that the first read finds the debt's music, and no spell between.

**3. Back PAUSED.** Section 17 says check 4 asks. My verdict 7a-a (29 Dec) said the name goes; it was never built, and the stories still draw PAUSED in 1 return of 5, not 1 in 100. `returns` excuses every one of them, whatever the code does.
   The four (main 2172, main and release 2632, release 2680): without the name none is red and none needs an excuse. They are GREEN.
   Trial, the name out (back-paused-name-out.patch; on an address that is theirs nothing is wanted, without a name): 34 new reds, all check 4, 17 main and 17 release, none gone. 208 red, and 210 with main 1269 and release 1894 held.
   Those 34 are what the name was hiding. In 27 the service itself ended the debt as a silence soon after the read (25 SILENCED, 2 PAUSED), in most with no person's stop or pause before it, for example main 2186, 1321 and 2213. That is against sections 3 and 17. I have NOT found the reason in the code. The other 7: 5 with no debt at all (main 1215, release 1358, 1364, 2582, 3774), GAVE_UP main 1775, CHOSEN_ELSE main 3502.
   Order: take the name out alone, at today's weights, so the code's fault shows; I sign that as tried. Then the code. Only then the weight of 1 in 100 and the targeted run, or the change of weights would hide it again.


# Eighteenth round, 30 Dec 2026

- **cd979b4b (count script): SIGNED.** Blob ids: scripts/count-stories.sh **ef5890a7a0a85551dce447bc9f56292874bd3538**.
- **First count signed with it: ee3bea9a, 183 red, 9 of them held.** scripts/count-stories.signed **3a2b9d21fc6200d6be62e721b6b893fa23835319**, the file signoff-220/round18/count-stories.signed, to be committed alone.
- 7191c21f: not judged; it waits for its second commit.

**1. The attacks again** (scratch repo, real results of 5d39674e; 254 script tests pass, rerun by me).
   | Attack | Before | Now |
   |---|---|---|
   | approved excuses widened over their own red stories | 130 | 183, 53 held; still 183 after `--sign` |
   | 30 reds removed by a weakened check | 153 | 160 (7 of them are held), "JUDGE CHANGED, NOT SIGNED", greens "not signed" |
   | the signed file written from a run with held stories | 180 | 183, 3 held, by `--sign` |
   | reds hidden, signed file edited to match, one commit | 142 | 142, "JUDGE CHANGED, NOT SIGNED" |
   | the same, the signed file naming the new commit and committed alone | - | **142, no word**: only the blob id shows it, as agreed |
   | the signing commit amended | - | no word: only the blob id |
   | the signed file names a commit that doesn't exist | 183 | no count |
   | the signed file says `HEAD`, or any branch name, for its commit | - | **no word, and "JUDGE CHANGED" is off for good** |
   | a weakened file that isn't on the list, or a pom | - | **160, no word** |
   To close with the release commit (both tried, hash-and-list.patch): the signed commit must be a hash; the list also gets evening/Evening.java, which the stories use (jdeps, everything RandomStoryTest reaches), both poms and .mvn. None of these four has changed since 5d39674e, so nothing has slipped through and it doesn't stop this signature. A NEW helper class stays unseen until it is listed: I run jdeps at each sign-off.
   `--sign` writes the code's ceilings, raised ones too; the same run names each. A ceiling is signed only where this file says so in words.

**2. `--release run:seed`: good enough, with these conditions.**
   - Only with `--sign`, one story per option, no ranges. Refused if the story isn't held now, is red now, or doesn't exist.
   - It takes away the old red ONLY. A name that wasn't approved for the story and is over its ceiling keeps it held. So main 1269 can't be released under section 21's name.
   - Its line: run, seed, old check, the commit. Later `--sign` runs keep it; it goes when the story is red again, and the story needs a new release.
   - Every count prints the releases since the last signed count, by seed. Each stands in this file with its reason.
   Likely the first two, not released yet: main 2833 and release 167, see 3.

**3. The first signed count.** Agreed: ee3bea9a's code and stories, every held story red. By the new script that is **183 with 9 held, not 181 with 7**: main 2833 and release 167 are cured by ee3bea9a, but they were signed red and excused, so they are held until released. 174 are red by a check.
   How the file was made: the results of my own full run at ee3bea9a, put through cd979b4b's script with `--sign` in the scratch repo; then the commit id in its `signed` line set to ee3bea9a by hand, as the script didn't exist at that commit. Nothing else by hand. The 120 ceilings are unchanged. Against 5d39674e: release 1269 and 1673 no longer red, main and release 2632 red as "held", four excuses gone.
   Until the next signing a count will say JUDGE CHANGED for the script and its test: right by its own rule, and covered by the id above.
   For information, NOT signed: cd979b4b as it stands, with 7191c21f in it, against the old signed count: 186 red, 11 held. Not in ee3bea9a's count: main 3054, 3141, 3221, release 3498 red; release 2883, 3640 held. Green: inside 310, main and release 1801. For the rule 1 round.


# Nineteenth round, 30 Dec 2026

- **c5078ec4 (script): SIGNED.** scripts/count-stories.sh **4096da67723ea09d9d7625b9d2e4999fa1d79430**. 291 script tests pass, rerun by me.
- **e960d37d, bce01e27: SIGNED**, as tried. **a0d6a229 (the heir takes the group's wish as it is): SIGNED** too, as tried in round seventeen; it came in while I was at work.
- **New signed count: a0d6a229, 235 red, 24 of them held** (20/34/5/152 red by a check). scripts/count-stories.signed **c0ee4bc2ae1f75afdadfc4a8e5efc699212983de**, the file signoff-220/round19/count-stories.signed, written by `--sign` from a full run on a clean tree, no release, nothing by hand. To be committed alone. Ceilings: the two names that went are out, the other 110 unchanged. At 2b6d9539 I counted the same 235, the same red lines and 24 held.
- Rule 1 (7191c21f, f7e38042, 8aa417cb): holds in my cases. 727e79b9, 2b6d9539: not wrong, but not enough, see 2.
- Names for main 2900 and 3054: REFUSED, see 3. No story is released, see 4.

**1. The script.** All attacks of round eighteen again, plus the release: refused for a story that is red now, wasn't red, has only an unapproved name (main 1269), doesn't exist, or is given as a range. A released story that turns red again loses its release. `HEAD` and the poms no longer get through. Still open and known: whoever edits the signed file (the blob id shows it), and a new helper class that isn't listed (today jdeps finds none).

**2. The stop after a dropout.** Own unit cases (Zz.java.txt), report and read alike.
   (a) "A stop after the music was seen PLAYING is never undone":
   | Case | Holds? |
   |---|---|
   | the room itself, back PLAYING on the station's own address, by report or by a read; also a relay debt; also a press with no answer | yes |
   | an heir seen PLAYING on the own address after it has the debt, by report or read | yes |
   | an heir seen PLAYING after it leads but before the `Inherit` | **NO, undone** |
   | a member seen PLAYING before it comes to lead, stopped after | **NO, undone** |
   | anyone back PLAYING on our RELAY with no audio of ours going to it | **NO, undone once** |
   So the builder is right for the room itself on the direct address only. The relay row is section 3's own text (a dead connection may be playing out its buffer). It contradicts the owner's rule if that is meant without exception: his to decide.
   (b) "Once" isn't used up by a room merely back STOPPED: right. That STOPPED is a state; whoever stopped it out of reach is the owner's "Gets music back". The next stop, while it opens, is undone once, the one after is a person's. But two ways past "once" remain:
   - An heir counts anew: the leader's stop undone, then the heir's. The heir's own speaker was never out of reach.
   - On the relay, with a restore to the direct address unanswered: EVERY stop is undone (three of three tried), as any unanswered call switches the counting off.
   Tried together (trials-t1-t2-t4.patch):
   - t1: W8 only where this room has had a spell of its own since the debt was made. **Main 3054 green, no other story changes.** It also mends the heir before the `Inherit`, the heir on the relay, and the heir counting anew.
   - t4: only an unanswered call to the address where it STOPPED switches the counting off. No story changes; the relay case then ends after one stop.
   Neither mends the member that was PLAYING before it led: its first word as leader counts as a state. That needs a rule of its own.

**3. The names.**
   - **main 3054: no name; it is the code, and t1 cures it.** The stop is at room 1, an heir, 4 s after the hand-over. Room 1 was never out of reach, so there is no dropout there to excuse. The trial that left 35 rooms quiet took the whole exemption away; this takes it only from rooms with no spell.
   - **main 2900: no name; it is another story.** Red by check 4, not 2, and no person stops anything near it. An old timed-out call (from 6524) lands at 6576 and stops the room; the PLAYING of 6570, told at 6584, then pays the debt; nothing is owed and the room stays silent. RED, code or text.

**4. The 24 held** (23 seeds of a run newly held since ee3bea9a, and main 2833).
   | Name | Held | Fits? |
   |---|---|---|
   | what the person chose does not open | 14: main 555, 890, 990, 1226, 1397, 1629, 3405, 3590, 3890, release 555, 2540, 3310, 3640, 3890 | NO, see below |
   | our station failed | main, stale, inside 376 | yes: a person's stop, report lost, 111 s after the station died, before any answered restore |
   | a station dead under a restore that was seen opening | main 778, 2432, release 1462 | yes |
   | opens and stops by itself with a report | release 3693 | yes |
   | chosen, ended by itself after a spell | main 2833, release 2235, 2883 | NO. 2235: the station is the one that is owed. 2883: our own restore had loaded it, nobody chose it. 2833: next line |
   Those that fit stay held too: their names are over their ceilings, and ceilings are set once, after the count.
   **Released: none.** Release 167 needs none: with the paused name gone it has no excuse and is green. **Main 2833 I take back**: I called it really green in round seventeen; the red of that time is cured, but the name covers a second silence in it. It comes back TRANSITIONING on what our load was to replace, then STOPPED: that is section 20's limit. It waits for section 20's name.
   **"What the person chose does not open": yes, it goes.** But not simply. In the three I traced (main 555, 1226, 1397) the person chose the very station that was OWED, which was dead; that isn't "something else", so the wish must not end there. Tried (t2): the owed station chosen leaves the wish as it is; any other ends it, without a name. All 14 are held no more, no new red; main 2629 and release 441 get "a station dead under a restore" instead. Expected at the next count with t1 and t2: **222, 12 held**. I sign t2 as tried.
   "Chosen, ended by itself after a spell" has the same fault: it takes as "theirs" what the diary didn't last ask for itself. It needs its own look before the ceilings.

# Twentieth round, 30 Dec 2026

wip/relay-debt a0d6a229..fd547142. Script 4096da67 (signed id), rerun at b72333d1: 208, 14 held; at fd547142: 206, 14 held. Newly red: only main 2629 and release 441, both held. Evidence in signoff-220/round20/.

**1. dca9f260 holds.** Unit cases (unit/Zy): back PAUSED with only an old listener's audio is a state; with a listener since, after TRANSITIONING or PLAYING, or with no spell, it is a person's; a second spell starts anew.
**2. a40535a5 holds except A6.1 and A6.2.** Mended: A6.3, A6.4, B3r, B6. NOT mended, direct and relay: a member with no spell of its OWN, seen PLAYING after the leader's dropout; it leads, first word STOPPED: music comes back over a person's stop. `playedSinceSpell` needs a spellAt of its own; DS2 drops both rooms out, so it doesn't test this.
   Fix tried (t5): count "since" from the later of its own spellAt and the debt's madeAt, and in `inherit` use the LEADER's debt. A6.1 and A6.2 give SILENCE, no other unit case and no story changes.
   Same hole for PAUSED (A12, A13): member seen PLAYING since, first word as leader PAUSED: music over a pause, with or without a spell of its own. Section 23.3 speaks only of STOPPED; my advice is the same rule for PAUSED. Tried (t6): no red changes.
   Accepted: a leader's stop used up BEFORE the heir's own spell denies the heir its one (E2): quiet.
**3. b72333d1 SIGNED** (verdict code; equal to my t2).
**fd547142 holds by its counts.** Main 3650 and release 2450 green, none newly red. Cost, not in any story: a listener NEW since the spell was sent audio, the speaker closed it, nothing was told in between, the service shuts and reads PAUSED: music over a pause (F3). Without a shutdown (F1) the same happened before. Counting `joinedSent` alone as movement (t7) mends both but gives 5 new reds and cures none: don't build it.
**4. "Chosen, ended by itself after a spell" GOES, and "back going on what is not ours, which ended" with it.** Trials at b72333d1:
   - this name out: 84 newly red; both out: 192 newly red (main 96, release 76, stale 7, self 6, inside 7), all check 4, none green.
   - In all 192 the room stood on the address our load was to REPLACE and that load had no answer: section 20's limit. 190 have an OUT_OF_REACH debt; main 2358 and 3558 a LOADED one.
   - Where the name was counted, a station a person chose was never the last thing asked for: 0 times. Each choice was overtaken by a later press. The narrower name (a person really chose it, not the owed one) still covers 42 main and 47 release stories, all of that kind, so it would also say what isn't so.
   - Section 20's name takes their place, with round fifteen's conditions; one correction: the debt ends as SILENCED or STOPPED_BY_PERSON. Checked by machine: address, load, debt. Traced by me: six. Not checked: "told or read as moving" and "no act of a person since the return"; the name's code must ask them. Order: section 20's name in, then both out in the same commit, then count.
**Section 24.2, "paused after a dropout nobody noticed": the name is right, but fits only main 1215 and release 1358.** Both on a DIRECT address with no debt, away 4 s and 2 s, no Offline told. The relay has no part in a direct stream, so it can't tell.
   - main 924, main 3348, release 3118: NOT covered. Reads after the press failed and the load had no answer: code. Tried (t8): a failed read, debt LOADED with an UNSURE load, not moved since, counts as a spell: main 3348 and release 3118 green, none newly red; main 924 stays red, cause not found. The relay shows no break in any of the three.
   - release 1364, 2582, 3774: NOT covered, an Offline WAS told. In 1364 and 3774 it carried no `doing`, so no debt was made; in 1364 the new run had already read PLAYING, which looks like code. In 2582 I saw only that the Offline was told.
   - release 924 not traced. Ceiling 0 until these are sorted; then main 1, release 1.
**Held, 14 stories.** Fit: "our station failed" (main, stale, inside 376); "dead under a restore seen opening" (main 778, 2432, 2629, release 1462, 441); "opens and stops by itself" (release 3693); "forgotten by a kill" (release 3999: a silence pressed while away, killed, restored; its old red at 81 s is cured). Don't fit: "chosen, ended by itself" (main 1226, 2432, 2833, release 2235, 2883), gone with the name.
**Released: none.** Release 3999 should be, but the script refuses until a signed file holds its excuse: next round.
**Ceilings: none signed.** What I would set (main, release, stale, self, inside): our station failed 14, 11, 1, 1, 2; dead under a restore seen opening 31, 30, 4, 3, 3; opens and stops by itself 33, 37, 5, 234, 2. That is the count as it stands; I have read the held stories, not every one under these names. Set them once the code stands still.
**Signed file written** of fd547142: 206 red, 14 of them held; blob 1eafd68c2082f9e1b05e1fe5118fe856d6496983. Signed though A6.1 and A6.2 fail: no story shows them.

# Twenty-first round, 30 Dec 2026

wip/relay-debt fd547142..6f62d62c. Script 4096da67 (signed id). Count by me at 6f62d62c: 396 red, 14 held (20/33/5/324), the builder's number. Newly red beyond the two names: only main 3664. Evidence in signoff-220/round21/.

**1. d3a9bb82 (24.1): SIGNED for the count, with one FAULT to mend.** A held PLAYING pays nothing and asks a read; a STOPPED after it is a person's. But a denial outlives the call: read elsewhere while the call was open, then a newer read STOPPED at 3000 s with no call open, PLAYING at 3001 is still held (G2; without the early read it counts, G2c). The text says "only while a call may still have landed". `Named.readAt` never clears `denied`. No story shows it.
**2. 61d1f40d: SIGNED.** A6.1, A6.2, A12, A13, direct and relay: SILENCE.
**3. ac654292 (25.2): SIGNED.** Main 3348, release 3118 green. Cost: one failed read, then a real pause at the speaker, is undone (H1 to H3). Likely the reason release 877 and 3379 are in section 20's group; reasoned, not run at its parent.
**4. 6f62d62c: SIGNED.** Exactly the two names, their constants and ceilings.
**My 192 against his 194: they agree.** All of mine are in his; the two more are release 877 and 3379, the same case.

**The ten newly excused.** Fit: release 979, 1912, 2256, 2799, main 1724, 3841. Don't fit, four:
- Main 1143, release 1143: CODE FAULT, cause proven. `RoomDebts.soundedSinceMade` uses `heardAt - madeAt >= 0`. The old station sounded in the same second as, and before, the press for `second`; the tie counts it as sound SINCE, `outOfReach()` lets go, and the failure of the OLD station replaces the debt: the wrong favourite is loaded (unit/Zs, sounded at 3 and pressed at 3: radio; sounded at 2: second). With `> 0` (r21-tie.patch) both do the right thing and lose the excuse; no story turns red or green. In life the clock is in nanoseconds, so the tie is rare; the rules say equal times go by seq. A unit test must hold it.
- Main 1691, release 1691: question. The person chose another station, our own timed-out call then landed over it, and the code went on to restore OUR station (dead). The excuse speaks only of the dead station. Say in the rules what a late landing over a person's choice leads to.
- I do NOT ask that these names test "the dead station is the wanted one": tried, 12 stories turn red, and in main 1589 and 1872 the code follows the rules (the diary's wish is renewed by music still sounding).

**Main 3664: STORY FAULT, proven, but not as put to me.** The deck pause was not overlooked: `HouseholdDeck.pause` calls `wantsNothing` when nothing moves. What happens: 46652 deck pause, the wish is gone; 46719 back PLAYING, `Diary.hears` makes a NEW wish from the sound alone, over the standing pause; 46722 dropout; 46756 a DECK PLAY while the speaker is away. So the last press is a deck PLAY that never ran, not a pause. By section 11 it lifts the silence and asks nothing itself, so the wish made from sound stands and check 4 is red. The service owes nothing: under a standing deck pause a sound is no start (section 3), and a play that never ran makes no debt. The person who pressed play got an error, not music.
   Mend, in `Diary.hears`: over a standing silence a sound renews a wish but makes none (`wanted == null && silence(press, last(second, true))`: return). r21-3664.patch: main 3664 green, no other story and no excuse changes. The narrow form matters: refusing every renewal under a silence could let an older wish run out and hide a red. Put the sentence in section 11, check 4, and rerun with the faults in. Not built until you say so.

**Section 20's name, ready if the answer is "stay quiet".** Text: "a limit we chose: the old music failing as it opened, taken for a person's stop". Check 4 only, never check 2. All of:
 1. a load of ours was to replace address X and has no answer, or never arrived; X is what the load replaced, not its own address; what is wanted is that load's station;
 2. the speaker was away, or a read after that press failed (25.2), and it stood TRANSITIONING on X at its return; or the press came while X was opening after the return (main 2358). `back PLAYING` in a trace may really be an opening (`backAs`);
 3. the service was told or read that opening;
 4. the world ended the opening, no person; no PLAYING told and no sound between;
 5. no act of a person since the return; a deck play of X is allowed (main 1498, 1686), and a later press that never arrives gives the wish back as it was (main 843, 3448, release 843, 1401);
 6. the relay had not judged the station failed since the return;
 7. the service was told or read the STOPPED and ended the debt as SILENCED or STOPPED_BY_PERSON (cause OUT_OF_REACH or LOADED), in this room or in the heir that took the debt;
 8. one silence, until the next press, start or sound.
 As a trial (r21-name.patch): it takes 193 of the 194 and 34 older reds; 396 red would become about 169, of which 14 held. Left red: main 3458 (STOPPED told 3 s before the check, debt still open: rightly not this name). The 34: main 239, 322, 536, 636, 893, 1013, 1072, 1372, 1404, 1498, 1595, 1686, 2723, 3632; release 322, 674, 990, 1031, 1034, 1404, 1498, 1527, 1595, 1637, 1758, 3400, 3632, 3792; stale, self and inside 239, 322. I traced only some of these; the built name must be read against all. Ceiling 0 until then. It would be the largest name by far (main 109, release 92, stale 9, inside 9, self 8): it says what the service gives up, not that it is right.

**Release 3999: NOT released, though I still read it as cured.** The script refuses: "it has no excuse that the signed count holds for it". A held story's excuse is never written to the signed file, so a story that was red WITHOUT an approved excuse can never be released. My note of round twenty ("next round") was wrong. I did not edit the signed file by hand. The script needs a way (for instance: --release may also approve the one excuse named with it, as run:seed plus the text, within its ceiling), judged as a verdict file.
**Held, 14:** as in round twenty less the names that went, plus main 1143, 1724, release 1143, 3118. Release 3118's excuse was not checked by trace. The 1143 pair doesn't fit.
**Ceilings: none signed.** The code still moves (tie, G2, section 20).
**Signed file written** at 6f62d62c: 396 red, 14 of them held; blob bc370b28f00399bc21514043e68109401832688a, in round21/count-stories.signed. To be committed alone. It signs the count, not the open points above.
