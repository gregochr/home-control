# Open model failures: the checklist

4,000 seeds on wip/relay-debt `31393587`+ (main code as merged on 29 Dec), shortest steps each. Replay with
`-Drelay.model.show=N`, shrink again with `-Drelay.model.minimal=N`. "in our load" = that long after our next
`SetAVTransportURI`. Room 1 starts with a favourite (played on its own address, then moved) unless said otherwise.
Seeds listed by count are of the whole run; the steps are of the first one.

| Kind | Seed (more) | Shortest steps |
|---|---|---|
| Owed, left PAUSED on the relay | 1744 | speaker out of reach during the move; paused in the app while out of reach |
| Owed, PLAYING on the relay, silent | 2482 | room 3 paused; room 2 plays the same station; room 1 loses the relay, still says PLAYING; restart, its hand-back load fails |
| Owed, group broke up | 1315 (1933, 2167...) | pause; room 2 joins; favourite again (never connects); room 1 leaves the group; restart |
| Owed, coordinator left while our load failed | 3200 | out of reach during the move; presses refused; room 2 joins; room 1 leaves |
| Owed, app stop while out of reach | 67 (3452, 3497) | app stop during the move's load, speaker out of reach |
| Owed, vanished mid-load | 1728 (940, 3541) | favourite pressed again, speaker gone from the groups during the load, back STOPPED |
| Owed, holds nothing | 1951 (2837) | rooms grouped; favourite; room 1 leaves; play |
| Start-up: first heard stopped, then played | 2230 | pause in our move's load; app play; restart |
| Silenced room played on | 671 | pause that fails while playing on the relay; regroup; restart hand-back plays it |
| Load without Play over music (R7) | 19 (526, 1478, 3167, 3439, 3794) | toggle (pause) in our move's load; app play right after; restart |
| Person's stop undone (R3) | 523 (3371) | app stop just after the move connects, report late; restart within 1 s |
| Loaded over sound (R9) | 886 (2230) | rooms grouped; favourite; room 1 leaves; room 2's reports lost |
| Loaded over the app's choice | 2744, 3082 | our station's own address chosen in the app just after our answered relay load; then app stop, or restart |

In the 60 fixed seeds of `RelayModelTest`, on the service as of 29 Dec: seed 19 (R7, and V7) and seed 14 (R4: a
pause that did not reach the speaker only suspends what is owed). Both are the old service's.

## Not yet proven
The faults first fixed by PR 220's own unit tests (early and late STOPPED, the leaving coordinator, the old station's
PLAYING, a silent load then an app play) have no random seed pinned and proven on the base commit `16074db0`: the fake
now needs relay interfaces that commit does not have.
