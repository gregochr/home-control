# Backlog: ideas for after v1

Ideas the owner wants kept but not built yet, highest priority first. An item here is not planned: before it is
built it gets a plan (a `docs/STEP-*.md` or a PLAN section), reviews and, for a new decision, an ADR. Nothing here
changes v1's scope (CLAUDE.md, "Out of scope for v1").

## Repository housekeeping (at the end)

*Raised by the owner 2026-12-15: do both once v1's client moves are done.*

1. **Delete `hue-java-client`.** CineLight dropped it in plex-webhooks#65; liminal still uses 1.0.2 (its `pom.xml`,
   from jars committed in the liminal repo) until step 9g moves it onto hue-service. Once 9g has merged and nothing
   depends on it: optionally archive it first (`gh repo archive gregochr/hue-java-client`), then the owner deletes it
   (`gh auth refresh -h github.com -s delete_repo`, then `gh repo delete gregochr/hue-java-client`; irreversible, so
   the owner runs it), and removes the local copies (`~/IdeaProjects/hue-java-client` and
   `~/.m2/repository/org/gregochr/hue-java-client`). Drop the "leave the old libraries alone" line for it from
   CLAUDE.md in the same change.
2. **Rename `plex-webhooks` to `cinelight`.** `gh repo rename cinelight --repo gregochr/plex-webhooks`; GitHub
   redirects the old URL, and the deploy already uses the `cinelight` names (image, `~/cinelight`, database,
   `CINELIGHT_*`). Then: point the owner's local checkout at the new remote, change the `pom.xml` `artifactId` and
   the CLAUDE.md heading in that repo (a small PR), and update the `~/IdeaProjects/plex-webhooks` paths in this
   repo's CLAUDE.md and `docs/PLAN.md`.

## Ad-free Classic FM on the speakers: keep it that way

*Raised by the owner 2026-12-23, to check once the radio relay (step 11) is live.*

The owner pays for Classic FM Plus and has heard no adverts from the Classic FM Calm favourite (Global Player on Sonos)
since subscribing. The one advert heard in the office, on 2026-12-22, was on Global's public stream, which the dropout
test played by its address instead of the favourite.

- **Expected to need no work:** the relay learns the address the speaker itself is given for the favourite, so the room
  should hear what the favourite plays.
- **To check after the release:** play the favourite through the relay for a few hours and listen for adverts.
- **Not the subscription** (owner, 2026-12-26): Global Player on their Sonos is signed in to no account, so Plus plays no part there. Why there
  are no adverts is not known. The speaker probe found that the station's number alone
  resolves to the same stream address as the favourite (`docs/STEP-12B.md` section 7).
- **Never** play Calm by its public address in place of the favourite, and never copy the phone app's login or tokens
  into a service. An address may carry a token: treat it as a secret, as step 11 does for every station address.

## Music sources: Apple Music, Spotify and Global Player

**Being built since 2026-12-26: [`docs/STEP-12.md`](STEP-12.md)** has the plan. This entry keeps the reasons.

*Raised by the owner 2026-12-24, who agreed the direction: the layer is added when Apple Music is, and Global Player moves into it
at the same time. After liminal (9g) and CineLight (9h).*

**The idea.** Where music comes from is separate from what plays it. Today sonos-service does both.

| Layer | What is in it | What it answers |
|---|---|---|
| Sources | one new music service, with a provider each for Apple Music, Global Player and later Spotify | What can I play? |
| Players | sonos-service, perhaps others later | Play this, here |
| Clients | deck-adapter, liminal, CineLight | Which one, and when? |

- **They share one idea, an item**: a provider, a type (album, playlist, track, station) and an id. A source hands it out, a client
  passes it on, and a player that knows the provider plays it. The services still never call each other.
- **One service with providers, not a service each.** The providers do the same job in different ways. Sonos and Hue are apart
  because they are different devices.
- **It adds to `/v1` and changes nothing in it.** Favourites keep working, so no client has to move.

**The goal: nothing outside sonos-service depends on Sonos favourites** (owner, 2026-12-24). The test of the design is another make of
speaker: a new player service, with the clients changing only which player a room uses.
- The owner's list of things to play ("Calm", "Dinner playlist") moves to the music service. An entry names an item, and
  clients keep the entry's key instead of a Sonos favourite's.
- A Sonos favourite becomes one way for sonos-service to play an entry, not the entry itself. For Global Player's
  stations `docs/STEP-12B.md` aims to need none. On another make of speaker they depend on Global supporting it.
- What every player must do alike (play an item, pause, volume, ramps, groups, the media keys) is written down once, from
  what sonos-service does now. A player that can't do one says so in its catalogue.

**Order**, each step useful by itself:
1. sonos-service plays an item, and an Apple Music or Spotify share link as one. The open-source SoCo library does this over
   the speakers' local API (its ShareLink plugin). It is unofficial, and the account is the one added in the Sonos app.
2. The music service, with Apple Music search, and Global Player as its second provider.
3. The owner's own Apple Music library and playlists, if wanted.

**To settle in the plan:**
- **What moving Global Player means.** No official API for browsing it is known. Its stations may simply be the Sonos favourites
  that belong to it. Whatever moves, the ad-free Calm must stay as it is (the section above): never the public address, and
  never the phone app's login or tokens.
- **Where the relay (step 11) stays.** It learns each station's address from the speaker, which argues for leaving it in
  sonos-service.
- **Apple's rules.** Its Apple Music API needs a paid developer membership, and the owner's library needs a sign-in too, which may have
  to be renewed by hand. Its older search needs no key and covers songs and albums; whether it covers playlists is not known.
- **What the owner browses on.** A deck button always plays one thing, and favourites already do that. Search needs a screen.
- Which items the queue, the media keys and state must learn to name.

## Event history and a Kafka sandbox

*Raised by the owner 2026-12-16 as Kafka for an event bus, partly as a learning exercise for work. The decision is
ADR-0035: a table, not a broker.*

**Planned 2026-12-27: [`docs/STEP-13.md`](STEP-13.md)**, built straight after music sources and before v1 (owner). This entry
keeps the reasons; where they differ, the plan holds.

**Event history** (raised for after v1, owner 2026-12-16). A small client follows both services' `/v1/events` and writes
each event to SQLite, keyed by service, resource, `epoch` and `seq`, for plain SQL queries ("why did the lights
come on at 3 a.m.?"). It covers Sonos and Hue state and what the deck, liminal and CineLight did, through the
`clientId` on `command` events. The services and the existing clients don't change. A heating service, later,
joins as one more stream. It needs a STEP plan and the full gates before it is built.

*Radio cuts in the history* (owner 2026-12-23), built with it. Two sources, so one query can show that the line was
cut, whether the relay hid it and what the room did next:
- **The relay's cuts** (step 11) go only to the log today. To reach the history they must be in the event stream, for
  example a last-cut time and a daily count beside `reported.relay` in `household/home`. That is an API addition, so
  it is designed with the history, not before.
- **The line checks** of the owner's private stream logger, which see a cut even when nothing plays. They write to the
  same database as one more source and stay outside home-control. The logger's dated files can be imported, so
  nothing is lost by waiting. Its data describes the home network: it stays on the box, never in this repo.

*liminal and CineLight events in the history* (owner 2026-12-23), built with it. The services' `command` events
already show what each client asked for, through `clientId`, but not why: "the film paused", so "the lights came up".
Use what exists first, and change an app only for what can't be had any other way:
- **CineLight** acts on Plex webhooks, and Plex can send them to more than one address, so the history could receive
  them directly. Only CineLight's own decisions, such as choosing not to act, would then be missing.
- **liminal**'s sessions start and end inside the app. First check whether it already saves them somewhere the
  history can read; if not, it needs a small change in its own repo.

The STEP plan settles which events are worth keeping.

**Heating planner** (future, after a heating service). Optimum start: given targets such as "kitchen and living
room 19 °C by 18:00, bedroom 18 °C by 21:00", start each room's heating early enough, using the forecast. It learns
each room's warm-up from the history table: a physical model (radiator power and heat loss, fitted from cool-downs,
holds and warm-ups), a margin learnt from its own errors, and later perhaps a small gradient-boosted model on the
residuals. Targets could come from an iCloud calendar over CalDAV. First question: what Hive's API offers today
(unofficial cloud API, or the TRVs over local Zigbee).

**Kafka sandbox** (optional, any time, not part of the platform). A separate folder or repository with its own
compose file: one KRaft broker on `127.0.0.1` and a read-only SSE client producing the house's events to topics,
for experiments with partitions, consumer groups, compaction, resume and duplicates, and Kafka Streams. Not in
`compose.yaml`, no client depends on it, and the home-control gates don't apply.

## Alerts for every app

*Raised by the owner 2026-12-26; not now.* Each app the owner runs gets alerts as home control has from step 7:
liminal first, soon after its go-live, then CineLight, goldenhour and the rest. Each needs a healthchecks.io check of
its own, as `docs/STEP-7.md` section 2 says of the backup: a check that is already red hides the next failure that
shares it.

## An alarm that sounds when the broadband is down

*From liminal's old plan for working offline, closed 2026-12-25. The rest of that plan was for the design home-control replaced.*

A wake plays an internet radio station and its alerts go through a push service, so one broadband failure at alarm time takes the music
**and** the message about it. The speakers, the bridge and the services are on the home network and still work. Two ideas:
- **A sound of our own.** A file served over the LAN, played when the station cannot be, at the wake's own volume and ramp. It must be visible
  that it was used, the check must never hold a wake up, and a speaker has to play it with no internet: try that first.
- **The lights as a signal.** A wake whose music fails while Hue answers shows it with a light state that cannot be mistaken for the usual rise.

Open: which service serves the file (sonos-service already serves the relay's stream to the speakers), and whether the clock is right
after a power cut with no broadband.

## Adaptive lighting (lowest priority)

*Raised by the owner 2026-12-09, discussed and parked: "the lowest priority item on the backlog". Hue Labs once had
a scene that did this; the Labs were retired.*

**What it is.** Rooms set to adaptive follow a colour-temperature (and, late at night, brightness) curve through the
day: cool white around midday (about 5000–6500 K, 153–200 mirek) warming to about 2200–2700 K (370–454 mirek) in
the evening. The curve comes from sunrise and sunset worked out locally from a configured latitude and longitude,
with no cloud call. Every few minutes each adaptive room gets a colour-temperature command with a long transition,
so no step is ever visible; step 9's curved ramps are the tool for this.

**Where it lives.** A new *client* of hue-service, like "movie mode", never a feature inside the service: services
own devices and never run policies or combine devices (CLAUDE.md, Architecture). It would probably need nothing new
from hue-service: the event stream, the commands and the ramps cover it.

**The hard part is behaviour, not the maths:**
1. **A light coming on** should snap at once to the curve's current point, not come on at yesterday's colour and
   drift. Hue's power-on behaviour setting may soften the moment before the command lands.
2. **A manual change wins.** When someone sets a room by hand (the Hue app, a switch, the deck), adaptive stops for
   that room until its lights next go off and on. The client tells its own changes from anyone else's by the
   desired and reported state the service already keeps and the `X-Client-Id` every command carries.
3. **Other clients.** When CineLight dims for a film, adaptive backs off rather than fighting it. A reported state
   the client did not cause counts as an override, which covers this without a lock or lease between clients.
4. **Rate limits are no concern.** One command per room every few minutes is far inside the bridge limiter.

**Open questions for when it is picked up:**
- Is "who last changed this room" visible enough in state and events for a client to detect overrides cleanly, or
  does hue-service need to expose it (for example the client id of the last command that changed the room)? Keep
  the design open to that.
- Apple Home: Hue bulbs can already do Apple's own Adaptive Lighting through the bridge's HomeKit integration, and
  Hue has a natural-light scene of its own (not checked recently). If Apple Home becomes a client of these services,
  exactly one thing must own adaptive behaviour per room, or they will fight.
- Which rooms, the curve's end points, and whether brightness follows too: owner decisions.

## A sweep that finds a change no event told

With eventing on, a subscription that is live, has delivered and then goes quiet stays "known" (ADR-0045) until a
sweep reads something else. When a sweep finds a change that no event told within a few seconds, count it as a loss and
subscribe that source again. It helps the deck too. The milder Hue form is in `Reconciler`: a correction found by
reconciliation that the stream never told. Its own PR, before the history goes live.

## A read is marked by what has been applied, not by what has arrived

A full read is discarded only if an event was applied while it ran. An event that arrived before the read began and is
still waiting in its lane is applied after the read's answer, so the older value goes on top: a history shows new,
old, new, and if the newer change's own event was lost, the old value stands as known until the next event shows the
gap or a sweep reads. The read should be marked by what has arrived. Also on `main`; found by the model.

## One speaker alone that refuses its grouping or favourites is asked without pause (only if it is ever seen)
Not seen at home. It takes a home with a single speaker that answers 401 to one of those two requests, and answers the
other after the refusal: the household subscriptions are dropped and taken again at once, and their first events ask for
both again (ADR-0043). A test rig reached its limit of 2,000 requests with no time passing. Timed, with ADR-0045's reads
in, a refused grouping did not stop: 657 requests in 40 s, about 20 a second, against 13 when healthy, with `online`
changing 312 times.

The mend: keep the last anchor's two subscriptions while nobody is usable. It reaches into who the anchor is, and needs a
test over one speaker with the two answers in that order (`FirstEvents.answerLast` sets that up). Tried once, in
`resync()` alone: the requests stayed in bounds, but with events on the household subscriptions were then never dropped, so
their loss was not counted (ADR-0045) and `EveryoneBackWithEventsTest` failed. The loss would have to be counted some
other way, where the speaker is silenced or in `LinkCore`'s wiring.

## A speaker that fails one request still goes offline and back (only if it is ever seen)
Not seen at home. A speaker that resets one request, and answers the rest, is marked offline by it and online again by
the next answer. How often a return has it read is bounded (ADR-0043), but `online` still changes, up to twice in 10 s.

The change looked at and not made: a reset only asks for a check, as a timeout does, and a check with one answer is not
silent. Review found that it takes away what moves the anchor, what makes a failed read be made again and what brings a
refused subscription back, so it needs, with it:
1. the anchor still moving away from a speaker whose grouping cannot be read;
2. a failed full read being made again, since no change of status would ask for it;
3. a refused or reset SUBSCRIBE being retried on its own clock;
4. a speaker that resets everything still going offline (two silent checks), and commands to it still answering 503;
5. the same for 401 or 403 to one request only: the API is disabled only if no call of a check was answered.

Each offline and online cycle of the only speaker also subscribes to the grouping and the favourites again, and
browses. Neither is spaced. Measured over one fake speaker that resets every `Browse` (2027-01-02, requests in a minute):

- with the tests' rounds of events as they are: 103 to 143 in the first minute (200 runs);
- with the answer to the grouping read forced last in one round: 97 to 163 (1,000 runs);
- with it forced last every time: 104 to 159 in the first minute and 95 to 162 in the second, with 30 to 52 SUBSCRIBEs
  and 42 to 96 `Browse` in the two minutes (200 runs).

It is steady, not endless. The likely mend: space the subscribing and browsing after a return, as full reads are spaced.

An answer to a request sent before the failure does not bring the speaker back; only calls started after it do.

## A silent subscription renewed before its first-event check is held as live

Also on `main`; found by the model. Not an ordinary home: it needs the clocks to jump past a lease within 10 s of a
SUBSCRIBE.

1. A speaker grants a SUBSCRIBE and sends no first event.
2. Within 10 s the clocks jump past the lease (the host sleeps).
3. The renewal runs before the first-event check.
4. `checkInitial` finds the entry renewing, not active, skips it, and is never armed again.
5. The renewal is answered, the subscription counts as live and a full read restores: the state is stood by, though no
   change would be heard.

The likely mend: arm the first-event check again when it finds the entry renewing.

## The wait for a failed read is not started over (bounded by the sweep)

**Do next, in a small PR of its own after 221.** It can happen at home, with a router restart.

Found by the model. The grouping or favourites can stay `unknown` up to 5 min after one failed read, where a few seconds
would do. Main is no better in time: after a failed grouping read it asks nothing until the sweep, and shows the old
grouping as sure. There is one root, that the wait in `ReadAgain` is not what the failures since the last answer make
it, and two ways in, both after some minutes with no speaker to subscribe or call:

1. With eventing off, each retry that finds no address makes no call and doubles the wait all the same. The speakers
   return, a read fails once, and the retry already waiting stands for that failure. Likely mend: a retry that makes no
   call does not double the wait. Model seeds: order 116, seed 4037.
2. With eventing on, reads had failed in a row before the outage. Discovery's searches then read the grouping with
   success, but only `FullReads`' own read starts the wait over (a command's does not either), so the first failure
   after the speakers return is asked again at the old wait, doubled. Likely mend: any answered read of the grouping
   starts it over. Model seeds: order 158, seed 12520.

The model allows it only while such a grown retry is still to come, and never past the sweep (`Claims.grownWait`). That
allowance goes with the mend.

## A speaker named back by a dropped grouping

*Found by the random runs of PR 221's reference model, 2026-12-31. `main` has it too.*

sonos-service learns which players to check from the published grouping, and the listener hub drops a publication when
its queue is full. In this order a speaker is never said to be reachable or offline again, while it does not answer:

1. The household is settled.
2. A speaker leaves the grouping, and that is heard.
3. It is named back, and the hub's queue is full for exactly that publication.
4. Before the next grouping is read, no speaker answers.

The grouping held names it and player health does not, so what its checks find is thrown away and a command for it is
not refused at once. Its room stays published as gone, and the household says its grouping is not known. It heals by
itself: once it answers, discovery reads the grouping from it and health follows.

It takes a full queue on that one publication and then nobody at all answering. The likely mend: at each tick, have
health `follow` the held grouping when the two name different players.

The test that shows it: `HubDropStoriesTest` (sonos-service).

A second order of the same, found by the long run (2027-01-01): the dropped publication swaps the whole household, so
every speaker health tracks has left it and every speaker it names is new to health. Then nothing need be silent: the
speaker health knows still answers, so no search is made, and no speaker of the held grouping may be the anchor, so the
grouping is never read again. **It lasts until a restart**, and the grouping and the favourites stay `unknown`. A
speaker that comes back in that order can also stay `online: false, apiDisabled: true` until a restart (model seed
19247, eventing off).

`main` is stuck with the old grouping in the same order, and says it as if it were sure (read from its code, not run:
its tick searches only when no tracked speaker is online, and its sweep and resync read the grouping only from an anchor
health holds usable). It takes a full queue and every speaker of the household changing at once. The mend above would
cover it.

The same drop hides a speaker's restart: until the next grouping is heard, the subscriptions it lost by restarting are
held as live, and a word it sent before restarting can have its state stood by.

## An event that arrives under an ended lease and is applied under a live one is not counted lost

*Read from the code, 2027-01-01; not run.*

sonos-service judges whether a subscription is live when it applies an event, not when the event arrives. So a new event
that arrives while the wall clock is forward, past the lease, and is applied after the clock is put back counts no
loss, though ADR-0045 asks for one. It takes a clock jump past the lease and back within the time an event waits its
turn. The value published is right: it is the event's own.
