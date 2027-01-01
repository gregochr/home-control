# ADR-0045: A service says what it does not know; null means empty

## Status

Accepted, 2026-12-28, by planning, for the event history (`docs/STEP-13.md`). It binds every device service.

## Context

A `reported` state is built from what a device has said so far. Until it has said something, the member has had to
show a value anyway: null, `false` or an empty list. A live client does not mind, since the next event corrects it.
A client that keeps history does: after a restart a room showed no favourite, then a favourite, and nothing could
tell whether the favourite had been chosen then or had been there all along. The same value, null, meant both "there
is none" and "not read". No timer in the reader can tell them apart, because a read can fail for minutes and a
speaker that is idle says nothing at all.

Only the service knows which it is.

## Decision

- **What a service does not know, it says; null means empty** is part of the reported-state contract. "Does not know"
  includes "can't tell which", such as two favourites at one address.
- `reported.unknown` is an optional array of member names, sorted, left out when empty. A member named there is not
  stood by (`online` included).
- **A member's value is what it would be without `unknown`**: the last one heard, or the placeholder if none ever
  was. Losing sight of a source changes no value, so a client that does not read `unknown` sees no difference.
- Every member not named is the service's word. A null or a missing member means there is none.
- **A member is known only while the source it comes from is heard without a break**: from a successful read or
  event, until the connection, the subscription or the event that would have told of a change is lost, and then again
  from the next complete word of that source. Silence by itself costs nothing: a speaker says nothing while nothing
  changes. A member worked out from several sources is known only when all of them are. A group's shared members need
  the coordinator's sources and a grouping that agrees with them: while the topology and a player's own transport
  disagree about who leads, or the coordinator itself says it follows another, they are unknown. A room that leads
  itself needs only its own transport for what it plays, so it is known even while the grouping is unsure; if its own
  transport says it follows another while the topology is lost, what it plays is unknown. A member with a usable
  player is known through its coordinator if the last word of its own transport agrees with the topology, or it never
  gave one, whether or not that transport is still heard; if that last word contradicts the topology, what it plays is
  unknown until it is heard again.

**With eventing on, a source is known only while its subscription is live**: granted, renewed in time, and not one that
was granted and then sent nothing. Refused, expired or not yet granted is unknown, steadily: a read still brings the
value, but restores nothing, so nothing alternates between known and unknown. When `eventsSilent` becomes true, that is
a loss of the sources it covers, and reads restore nothing until an event has been heard. A lease that has just ended
stands by nothing from the next report, whatever set it off: until then a value rightly known before it ended, and
unchanged, stays as it was last reported. It is counted lost, and asked for, by the next event or read that looks, or by
the tick's sweep, 60 s at most.

**Nothing restores what health no longer stands for**, with eventing on or off, no read and no first event: a
player's own source only while that player is usable once a read's answers are in, or as an event is applied, the
grouping only while some player is usable or not yet checked. An offline player keeps its subscriptions until they
lapse, so a live subscription alone does not say this. A room that says `online: false` must not have its volume
vouched for by a late answer. Values never change.

**No report says a room is offline and stands by what it plays or holds.** A Sonos room whose player is offline or
refusing names everything it plays, and `volume`, `muted` and `fixedVolume`, whoever leads its group; a group whose
coordinator is offline or refusing takes nothing from it. `coordinator` and `members` hang on the topology only. A Hue
room, zone or whole home that says offline names its lights. This is derived from the health the report itself shows,
not from the loss of a source, which may be told after it: any publisher reads health as it is. Where `online` is not
known, the sources alone decide.

**A report stands by nothing whose loss has been counted, told or not, or whose subscription's lease is over.** The
second counts nothing: a report reads, without any lock of the subscriptions, the last lease granted for each source it
stands on (the household's two keep theirs whoever the anchor has become since), so what is worked out from two sources
needs no look of its own for the pair. A lease is renewed at four fifths of its time, so neither a normal renewal nor a
wall clock that moves by a second reaches an end; a renewal that answers after it has is a loss already. With the clock
put back the next report says the value known again (an event or a read that arrives meanwhile does count the loss:
see the table, "no live subscription"), and each tick has what is held reported again, so that it is said
within 60 s though nothing else happens; an unchanged report is not published, and this asks no device anything. The
sweep is left to the tick: asking for it from under a report's lock is not needed for what is shown.

A loss is counted in one step and told to the listeners in a later one, and a report can be made between the two: by a
command's read, a browse of the favourites, or anything else off the hub's thread. So a report looks, as it is made, at
what is counted lost of the sources it speaks of, and names their members unknown. A source stays doubted from the count
until it is both made up for and every loss counted of it has been taken in by the listeners, so a read that makes up
for a loss before it is told shows its values as unknown until then; what a report reads live, it reads before this
look. Only what has been told makes a member known again, so this look never makes anything known sooner. A read makes
up for a counted loss only if nothing has been counted since it began, the browse of the favourites included.

| Source | Certain while | Lost by | Restored by |
| --- | --- | --- | --- |
| Hue bridge (`on`, `brightness`, `mirek`, `activeScene`, home `on` and `unresolved`) | a full read was finished on the present stream connection and that connection is still held | the stream ending; a reconnect forced by reconciliation, said before any corrected value; going offline, however it happens, which says the stream is lost ahead of saying offline, and which ends a caught-up stream that is still held | a full read finished on the present connection, still held and not told to reconnect, even if offline was said while it ran, its values and the fact that they are heard reaching the service in one step; one on a connection that going offline has ended restores nothing; while the bridge is not usable no light's state is stood by (`unresolved` still is, while the stream is held). Only a refused key leaves the stream held, so its being accepted again is enough then |
| Sonos AVTransport of a player (what is played) | its subscription is live, same SID, `SEQ` without a gap | a `SEQ` gap (a wrap, a duplicate or an old one is none); a renewal given up (the retry timed out, refused, 412, unreachable, the API disabled) or granted after the lease ended, not a first try that times out; a new SID; an oversized or unreadable NOTIFY; a dropped, refused or silent subscription; the player silent to two checks in a row (one changes nothing), offline, refusing, asleep or gone; changes dropped because a listener queue overflowed | a successful read begun after the loss, with the subscription live before and after it and the player usable once its answers are in, however late they are; or the first event of a new subscription (`SEQ` 0) that arrived after the loss, with the player usable when it is applied; not an ordinary event, which may hold only what changed |
| Sonos RenderingControl of a player (`volume`, `muted`, `fixedVolume`) | as AVTransport | as AVTransport; it takes nothing from what is played | as AVTransport |
| Sonos topology (`coordinator`, `members`, `playersFound`, which hangs on this alone, `unresolved`, which hangs on this and the favourites, and the shared members of a group) | the anchor's subscription is live and the read its last event asked for succeeded | as AVTransport, on the anchor's subscription; a failed read of the topology, a search's apart; with eventing off, the last player that was usable or not yet checked ceasing to be either | a topology from a read begun after the loss, with the subscription live and, once it is answered, a player usable or not yet checked |
| Sonos favourites (`favourite` where only the list tells, `unresolved`) | the anchor's subscription is live and the last read of the list succeeded | as AVTransport, on the anchor's subscription; a failed read of the list; with eventing off, the last player that was usable or not yet checked ceasing to be either | the list from a read begun after the loss, with the subscription live, so there is a usable player to be the anchor. A list read is always shown; only its certainty depends on this |
| A Sonos household's or room's `online` and `apiDisabled` | enough players have answered a check to say it: one usable or refusing says it, "none" needs every player to have answered. A player no longer heard is known to be offline | a player that had answered leaving the topology and coming back | the next answer |
| A Hue room's, zone's or whole home's `online` | a first attempt to connect has ended, or a change of the connection has been told; the home's also not while the bridge is usable and not yet read | (never lost: it is the service's own state) | the first of those |
| Hue `tlsFailed` | a handshake has answered or failed its check, a full read named another bridge, or the stream caught up | (never lost: the last verdict holds) | the first of those |
| Hue `keyRejected` | a call has succeeded or been answered 401 or 403, or the stream caught up | (never lost: the last answer holds) | the first of those |
| `relay` | the relay has given its status | (never lost) | the first status |
| `eventsSilent` | at least one subscription is held (live, or its lease over and not yet found so by the tick, 60 s at most), or eventing is off. "Silent" is also said while a silent one is being tried again, though none is held | no subscription being left; "not silent" with none held is unknown | the next subscription |
| Music `artist` | the item has been looked up, or is of a kind that has no artist | (never lost) | a successful look-up; with no country set, never |

**How long a Sonos loss can last** (eventing on, production timings). Seconds unless said; "next subscription" is a
new one's grant and first event.

| Loss | Restored by | Longest |
| --- | --- | --- |
| Eventing starts, a new subscription, one swept or dropped | its first event (grouping and favourites then read) | seconds after the grant; refused: retried up to every 5 min |
| Lease ended, not yet swept (unknown from the next report) | the sweep subscribes again | 60 s, then the next subscription |
| A report made while a lease was over, the clock since put back | the tick's report of what is held | 60 s |
| Lost though its subscription is live, with no read waiting (the one ask spent while the lease looked ended, say) | the tick's net | 60 s |
| Subscription or renewal failed | the retry, or the player's status when it was unreachable or had its API off | 5 min of back-off; about 60 s after the player is back |
| A subscription that sends nothing (silent after 10 s) | its first event | no bound, by design: it ends with that event, or with a new subscription (a renewal granted on another SID, a new address or boot) |
| Gap, unreadable or oversize NOTIFY, overflowing lane, late or moved renewal, event over a newer read | a full read at once | a failed read: 1 s, doubling to 5 min |
| A read overtaken by an event, again and again | asked again 1 s after each | as long as events keep overtaking |
| A grouping read that failed (a loss of its own) | a retry while the subscription is live; else the next subscription, or the net | 5 min |
| What a queue was filled from (`favourite`, `item`, `streamTitle`) | only an event that names the queue's source; no read does | no bound, by design |
| Not vouched for: no live subscription (a later event, a read, a browse) | one read after 1 s; else the sweep, or the net | as a lease not yet swept |
| No anchor, because every player is unusable | nothing is asked; a player's return | about 60 s after it is back |
| Player unusable, or nobody left | the player's return | about 60 s after it is back |
| The only player back at a new address | rediscovery finds it | 5 min |
| A player that had left the topology | a topology that names it again | no bound, by design |
| Listener queue overflow | a resynchronisation, favourites included; the transport of a member that is not a coordinator by the net | 5 s, then as a failed read; a member's transport 60 s |
| A favourites browse that failed | a retry while the subscription is live; else it is counted lost: the next subscription, or the net | 5 min |

The tests of the rows of the first table:

- Hue bridge: `StreamHeardTest`, `EventStreamLoopEdgesTest.theCacheIsLostWhenTheStreamDropsAndHeardAgain...`,
  `BridgeHealthDeliveryTest`, `ReconcilerReconnectLogTest.theStreamIsSaidToBeLostBeforeTheCorrectedValuesAreTold`,
  `CatchUpToldOnceTest`.
- The eventing rule, end to end over one speaker: `LinkRulesTest` (refused, silent, a topology read that fails, an hour
  of renewals that sends nothing).
- Sonos AVTransport and RenderingControl: `SourceRowsSubscriptionTest` (subscriptions), `SourceRowsReadTest` (gaps,
  unreadable NOTIFY, what restores, a read overtaken, dropped changes), `EventingTest` (oversized NOTIFY),
  `SourceRowsRoomTest` (what each loss takes, offline, refusing, gone).
- Sonos topology and favourites: `SourceRowsReadTest`, `SourceRowsRoomTest.lostOnTheTopology...` and
  `lostOnTheFavourites...`, `FavouritesCacheAndModelReaderTest`.
- The household's members: `ProjectionKnownTest`, `HouseholdUnknownTest`. Music: `ArtistLookupsTest`,
  `LibraryServiceTest`.
- Values are as they were before the member: `ValuesAsOnMainTest`.

- The player silent to the checks counts after **two** checks in a row, not one: a single slow answer loses no event,
  and a lost one shows in `SEQ`. So that loss may be noticed one check late.
- A failed read of a lost source whose subscription is live is asked again after 1 s, then twice as long each time up
  to the sweep's period, the favourites list included. An answer to a read of that source, whoever made it (a
  search or a command included), starts the wait over. A retry that finds no address makes no call, and waits the same
  time again. The shorter of two waits wins, and a player that has left the topology is forgotten with what was
  its own; the grouping and the favourites are the household's, and are asked of the anchor of the time.
- A household loss that was found to count before a new anchor was granted and read asks that anchor to read again.
- A source found not to be vouched for (no live subscription, a lease just ended, no anchor) is counted lost once, and
  a player that may be heard is asked for one read after 1 s: the look that found it may be out of date by then. With
  no live subscription that read restores nothing and asks no more; the sweep, the first event or the net does.
- **A net under all of it.** At each probe tick (60 s), after the subscriptions' sweep, every source that is lost though
  a read could restore it now is asked for once: its subscription live, its player to be heard, and no read of it
  waiting or running. A silent, refused or dropped subscription is not live, so it stays quiet, and a read that keeps
  failing has its retry waiting, so the net adds nothing to the back-off. The household's two are asked of the anchor of
  the time. The same without eventing, where every subscription counts as live: the periodic read covers neither the
  list nor the transport of a member that is not a coordinator.
- The household's two sources belong to the household, not to a player: whoever becomes the anchor is asked for both,
  whichever player's change made it so (as well as at each change of the anchor's own status), and without eventing a
  loss asks the anchor once unless a read is waiting.
- Without eventing a read of the grouping or the favourites that was made and failed, a command's or one of the source's own reads,
  is a loss always, also when the player asked has gone meanwhile, and the anchor of the time is asked after the usual
  wait. A search's failed read says nothing. A command's read follows a change the service made, and the periodic read
  is the only clock there is without events, so their failure leaves the grouping older than promised. A search asks
  whoever it finds, so its failure says nothing of the grouping, whose age stays bounded by the periodic read. A read
  that could not be made because its player had already left the topology says nothing: no loss is counted, and the
  anchor of the time is asked in its place at once.
- With eventing on or off, a topology read made for something else (a command or a search, say) need not restore a
  lost grouping: the source's own next read, due within its wait, does.
- Where the listeners' queue is full, the household's `online`, `apiDisabled` and `eventsSilent` may still be counted
  from the players held before the dropped change: for a minute at most, or until a grouping is next heard where the
  newest one was the one dropped (docs/BACKLOG.md).
- A loss is never queued work. It is a flag, told with every other one found since, before the next queued change, so
  that a queue that is full cannot be filled by the news of its own drops. A loss can therefore overtake what was queued
  before it: that restores nothing.
- A subscription that is live, has delivered once and then goes quiet stays known until a sweep finds what it did not
  say (see the backlog).
- What a queue was filled from (`favourite`, `item`, `streamTitle`) only an event says. After a loss they stay
  unknown for as long as no event names the queue's source again, which may be a long time. An event names it only
  if nothing of what plays was lost from the event's arrival to its telling: one that waited through a loss gives
  its values and is not stood by for the queue's source. If a read had made up for that loss before the event was
  applied, the event's older words have gone over the read's: that is a loss like any other, counted and read
  afresh. Nor does any event, a first one included, name it from a player that is not usable as it is applied.
- **With eventing switched off** the periodic read is the source: known from read to read, so a change is told up to
  one sweep late. Only then is that enough, and only while there is somebody to read from: a player that is usable,
  or one not yet checked. When the last of them goes (offline, asleep, refusing, gone, or found never to have been
  there) the grouping and the favourites are lost at that moment, and a read begun afterwards, from whichever player
  answers first, restores them. While another player is usable nothing is lost: the next sweep reads it there, and a
  failed read is a loss.
- A player whose leader changed in the topology is asked once what it is loaded with, and the sweep asks any member whose
  own word contradicts the topology.
- A search that has ended with no household to follow has found nothing, and knows it: `playersFound` 0 and `online`
  false are said.
- A first topology that names no room is said as it was last read, `playersFound` 0, like a search that found nothing: there
  is no player whose going could lose it.
- The construction keeps the rule: each member is a `Known` (said or not, carrying the value shown either way), each
  state type has one builder that must be given every member, and `unknown` is derived from them, so the two cannot
  disagree.
- The member is additive. It changes no other member's value or meaning, and emits no event of its own beyond those where
  `unknown` itself changes. It does cost device calls, and these are all of them: a read of a player whose leader
  changed; a browse of the favourites at each loss of them; a full read after a renewal that came late; a read of the grouping
  and a browse of the favourites when another player's change has made a new anchor; without eventing, the same once
  for a loss of them that no read is waiting to make up; a read asked of
  a new anchor when a household loss was found to count only after it was granted and read; the sweep's read
  of members that contradict the topology; one more read, after the shortest subscribe back-off, when an ordinary
  event overtook a full read of a source that was still lost; and, while a source is lost though its subscription is
  live, a failed full read asked again, after that back-off and then twice as long each time, up to the sweep's period;
  one ask after that back-off when a source is found not to be vouched for; and the tick's one ask of a source still
  lost that could be read.
  For a player never reached they are its second silent check and the topology read after it.
- Commands, `desired` and settling do not read it.
- A client that shows the current state may ignore it. A client that records or compares must not take a named
  member as a change.
- The type and its OpenAPI field are shared (`Unknown` in `platform-core`, `FieldSpec.unknownMembers()` in the
  starter). A new device service follows this rule with them.

## Consequences

- A reader of history needs no timer and no knowledge of how a service reads its device.
- Every new `reported` member must answer when it is known, and is tested unread, read as empty and read as a value.
- A service written without the member is taken at its word: everything it shows is said.
- Some answers depend on what the service itself did before a restart (the title of a stream it started). Those are
  unknown, not empty, while what was there before the restart is still there.
- What the service has sent is kept as a record that is only added to, by a digest of the address: each title it was
  sent under, or none, written before the send, and whether it was found loaded at a player's first word (a member's
  word of whom it follows is not one, and an address this run had noted as sent before that word is not found by it). No
  event, play or move takes anything back. An address once found has an unknown title whatever is sent afterwards.
  Accepted: one loaded by an earlier run, on a player whose first word comes after this run has sent it elsewhere, is
  not found. Otherwise a title is stood by only for the coordinator's own play of an address sent under that one title,
  and is known to be none only where the address was never sent under one. The price, which is accepted: an address once
  sent under a title or found loaded, started later by somebody else, on a speaker this service did not last play it
  on, has an unknown title; one address under two titles stays unknown until a restart. Also accepted: where this
  service played an address on a speaker, somebody else loaded something else there, and then starts the address there
  again, the title of this service's play is said, as known: it is the only title that address was ever given. The record
  holds 1,000 addresses, then forgets the one noted longest ago that no player is loaded with.
- Two or more favourites in the list held that play from one address are never told apart, whoever played one.
- Also accepted: a favourite edited in the Sonos app to an address this service has sent under a title, whose play is
  not answered before the list is read again, is not noted under its new address.
- The reads a player's return asks for are at least 10 s apart (ADR-0043), so a second return within 10 s of the first
  leaves what that player, and as anchor the household, lost in between unknown for up to 10 s longer.
