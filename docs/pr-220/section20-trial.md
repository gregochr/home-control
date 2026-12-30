> Copy for the parked branch, 30 Dec 2026. The section 20 trial (pr220-section20-trial.md). Its branch is wip/trial-s20. Never merged to main. File names it mentions that are not in
> docs/pr-220/ (signoff-220/, triage and audit notes, patches, scripts) were working notes and are not kept here.

# PR 220: the section 20 trial (builder 7, 30 Dec)

Nothing of this is on wip/relay-debt. Branch wip/trial-s20: (i) 5657167b, (ii) e060241f, (iii) 99d6dc27. Counts by scripts/count-stories.sh on clean trees, signed file 1eafd68c. All three say JUDGE CHANGED, NOT SIGNED (the two names are out of the harness).

| | red | held | ch1 | ch2 | ch3 | ch4 |
|---|---|---|---|---|---|---|
| ac654292, names in (today) | 205 | 17 | 20 | 33 | 5 | 130 |
| (i) names out, code as now | 396 | 14 | 20 | 33 | 5 | 324 |
| (ii) nobody's, once per spell, <= 30 s | 300 | 24 | 20 | 84 | 3 | 169 |
| (iii) the same, <= 10 s | 322 | 24 | 20 | 65 | 3 | 210 |

Against (i): (ii) takes 155 off check 4 and adds 51 to check 2; (iii) takes 114 off and adds 32. No excuse name for the new check 2 was added, so they show as red.

## What it took (the text and the code disagree in two places)
1. Row 16 (Restore.quietByAPerson) refuses these by itself, because the room "played there" before the spell. Changing the fold alone cures nothing.
2. RoomSight.openedThere (in older()) records an opening on the replaced address as "played there, so a stop after it is a person's". That is the opposite of section 20. A held TRANSITIONING report never becomes `was`, so the trial remembers the sighting itself (a new field openingAt).

## The trial is rough
No tests, not fit to build from. The mark is an odd clock reading in dropoutStop; "music not HEARD" is taken as owed.load() != 0, so a debt with a music press but no load of its own is left out; 30 s runs from the first word after the spell. Sampled check 2 adds (main 579, 611, 653, 1071, 2296, 2775) are each a STOP at the speaker while it opens; every new check 2 line says "after STOP at the speaker", but I have not traced them all.

## What stays red under (ii)
59 stories of the 194 under the two names (all runs). Main run: 28; 27 of them opened and gave up MORE THAN 30 s after the first word, the other is main 3458 (no decision at all, the diary still asks). The fake world has a speaker still opening for 1 to 60 s (Weights.BACK_STILL_OPENING_FOR, no source beside it); section 20 assumes at most 30 s. One of the two is wrong, or those 27 stay.

## Ten of the stories: what was pressed and heard
Under (i), and today without the names, each ends the same way: the speaker comes back, gives up, and the room stays silent. Nobody pressed stop after the favourite in any of them.

| main seed | pressed, as the speaker dropped | then | (ii) |
|---|---|---|---|
| 21 | radio favourite, after a deck pause 7 s before | 42 s later, opening the old second station; stopped 8 s on | music |
| 46 | radio favourite | 64 s later, opening the old album; gave up 45 s on | silent |
| 71 | radio favourite | opening the old second station, which dies; stopped 21 s on | music |
| 80 | second-station favourite | 85 s later, back on the old radio; found stopped 6 s on | music |
| 114 | radio favourite | 50 s later, opening the old album; gave up 5 s on | music |
| 360 | second-station favourite | opening the old album; gave up 36 s on | silent |
| 447 | radio favourite | 105 s later, back on the old second station; found stopped | music |
| 465 | radio favourite | 28 s later, the same | music |
| 474 | second-station favourite | 77 s later, on the old radio (its station dead); found stopped | music |
| 795 | radio favourite | 61 s later, back on the old second station; found stopped | music |

## Seeds
ii cured main 74 21 71 80 114 322 447 465 474 478 543 551 585 645 658 709 795 843 853 893 1013 1096 1146 1171 1203 1241 1372 1404 1533 1543 1586 1595 1645 1656 1686 1704 1824 1838 1925 1986 2041 2073 2191 2192 2233 2242 2333 2361 2537 2702 2761 2845 2878 3061 3067 3188 3232 3247 3273 3369 3387 3403 3448 3467 3480 3555 3632 3656 3702 3789 3849 3878 3894 3917 3980
ii cured release 66 21 29 54 71 86 212 322 447 459 543 551 569 585 630 637 676 709 711 761 843 884 1031 1096 1171 1182 1198 1203 1241 1300 1349 1377 1396 1401 1404 1527 1543 1595 1645 1758 1881 1925 1986 2041 2192 2233 2242 2361 2551 2702 2761 2883 3061 3077 3089 3282 3379 3467 3555 3632 3641 3702 3736 3847 3849 3905 3917
ii cured stale 5 21 71 80 114 322
ii cured self 4 21 71 114 322
ii cured inside 5 21 71 80 114 322
ii check2 added main 27 554 579 611 653 1071 1108 1328 1355 1705 1740 2134 2261 2296 2352 2417 2513 2679 2775 2846 3216 3257 3311 3463 3635 3666 3673 3831
ii check2 added release 19 398 611 895 950 1585 1849 2296 2352 2417 2513 2539 2679 2775 2916 3511 3600 3619 3673 3938
ii check2 added stale 1 45
ii check2 added self 3 312 395 398
ii check2 added inside 1 395
ii other added [(('release', 1485), 'check 4'), (('stale', 296), 'check 4')]
ii names-red still 59
iii cured main 54 21 80 114 322 447 465 474 478 543 554 585 645 709 795 853 1013 1096 1171 1203 1241 1372 1533 1543 1595 1656 1704 1824 1838 1925 2041 2073 2233 2242 2333 2361 2537 2702 2761 2845 2878 3061 3232 3247 3273 3369 3387 3403 3448 3555 3632 3656 3702 3789 3849
iii cured release 50 21 29 86 322 447 543 569 585 637 709 711 761 884 1031 1096 1171 1182 1198 1203 1241 1300 1349 1377 1396 1401 1543 1585 1595 1758 1881 1925 2041 2233 2242 2361 2702 2761 2883 3061 3077 3089 3282 3379 3555 3632 3702 3736 3847 3849 3905
iii cured stale 4 21 80 114 322
iii cured self 3 21 114 322
iii cured inside 4 21 80 114 322
iii check2 added main 17 611 1108 1328 1705 2134 2261 2296 2352 2417 2513 2775 2846 3216 3257 3311 3666 3673
iii check2 added release 13 611 950 2296 2352 2417 2513 2539 2775 2916 3511 3600 3673 3938
iii check2 added self 1 395
iii check2 added inside 1 395
iii other added [(('release', 1485), 'check 4'), (('stale', 296), 'check 4')]
iii names-red still 93

## Counts as the script printed them
```
count-stories: commit 5657167badb7e2e4ed3936bbd9cdc162be636100, tree clean
ids: count-stories.sh 4096da67, count-stories.signed 1eafd68c

run      planned  played crashed   red  held check 1 check 2 check 3 check 4 too-late other
main        4000    4000       0   183     6      12      14       3     148        0     0
stale        400     400       0    16     1       0       1       1      13        0     0
release     4000    4000       0   176     6       8      18       1     143        0     0
self         400     400       0    10     0       0       0       0      10        0     0
inside       400     400       0    11     1       0       0       0      10        0     0
total       9200    9200       0   396    14      20      33       5     324        0     0  JUDGE CHANGED, NOT SIGNED

```
```
count-stories: commit e060241fd2c168e301de949ccdcdb871465bffa7, tree clean
ids: count-stories.sh 4096da67, count-stories.signed 1eafd68c

run      planned  played crashed   red  held check 1 check 2 check 3 check 4 too-late other
main        4000    4000       0   137    10      12      41       2      72        0     0
stale        400     400       0    14     2       0       2       1       9        0     0
release     4000    4000       0   132    10       8      37       0      77        0     0
self         400     400       0    10     1       0       3       0       6        0     0
inside       400     400       0     7     1       0       1       0       5        0     0
total       9200    9200       0   300    24      20      84       3     169        0     0  JUDGE CHANGED, NOT SIGNED

```
```
count-stories: commit 99d6dc275da3c316b7f7bc2d2ffe68e8223d5354, tree clean
ids: count-stories.sh 4096da67, count-stories.signed 1eafd68c

run      planned  played crashed   red  held check 1 check 2 check 3 check 4 too-late other
main        4000    4000       0   148    10      12      31       2      93        0     0
stale        400     400       0    14     2       0       1       1      10        0     0
release     4000    4000       0   143    10       8      31       0      94        0     0
self         400     400       0     9     1       0       1       0       7        0     0
inside       400     400       0     8     1       0       1       0       6        0     0
total       9200    9200       0   322    24      20      65       3     210        0     0  JUDGE CHANGED, NOT SIGNED

```
