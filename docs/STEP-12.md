# Step 12: music sources (Apple Music first)

The owner raised this on 2026-12-24 (`docs/BACKLOG.md`, "Music sources") and brought it forward on 2026-12-26, ahead of
liminal's go-live and CineLight, because music is used every day. This is the detail. The direction agreed then stands:
**where music comes from is separate from what plays it, and nothing outside sonos-service comes to depend on Sonos
favourites.** **Reviewed adversarially (2026-12-26); the findings are folded in.**

| PR | What | Needs |
|---|---|---|
| 12.0 | A hardware probe of section 2 | The owner at home: it can be heard. Apple Music is added in the Sonos app (owner, 2026-12-26) |
| 12.1a | sonos-service plays an **item**: `POST /v1/rooms/{room}/item` | Nothing: **the owner said to assume section 1 works and build** (2026-12-26). 12.0 is run before it is relied on, and corrects it |
| 12.1b | The item a room is loaded with, in its state | 12.1a. The forms it reads are 12.0's |
| 12.1c | `shuffle` | 12.1a |
| 12.2 | Deck buttons: the item as a Companion variable, and how to make a button | 12.1b merged: it changes the deck's pact |
| 12.3 | The music service: the owner's own list of things to play, Apple Music search, Global Player as its second provider | A plan of its own, once 12.1 has been used |

12.1 and 12.2 give the owner Apple Music playlists on the deck. A button plays from 12.1a on; 12.2 lights it up. 12.3 is
outlined in section 6 only. 12.1a brings an ADR for the item as a concept.

## 1. What is known

- **SoCo's ShareLink plugin plays Apple Music links over the speakers' local API** (read 2026-12-26, `plugins/sharelink.py`,
  master). `AddURIToQueue` with, for each type (`<id>` as in the link):

  | Type (ours) | `EnqueuedURI` | DIDL item id | `upnp:class` |
  |---|---|---|---|
  | `album` | `x-rincon-cpcontainer:1004206calbum%3a<id>` | `00040000album%3a<id>` | `object.container.album.musicAlbum` |
  | `playlist` | `x-rincon-cpcontainer:1006206cplaylist%3a<id>` | `1006206cplaylist%3a<id>` | `object.container.playlistContainer` |
  | `track` | `song%3a<id>` | `10032020song%3a<id>` | `object.item.audioItem.musicTrack` |

  and a `desc` of `SA_RINCON52231_X_#Svc52231-0-Token`. 52231 is Sonos's service type for Apple Music: `sid × 256 + 7`
  for its service id 204. It is always a DIDL `item` with `parentID="-1"`, even for a container. Our `track` is SoCo's **`song`**
  row; its own `track` row has another key and is for other services. It is unofficial: a speaker update can break it.
- **The account is the one added in the Sonos app.** We hold no Apple password or token, and none is needed to play.
- Links look like `https://music.apple.com/gb/playlist/<name>/pl.<id>`, `…/album/<name>/<id>`, `…/album/<name>/<id>?i=<song id>`
  and `…/song/<name>/<id>`. A playlist of the owner's own has an id of the form `pl.u-…` once it is shared; one that isn't
  shared has no link and can't be played this way.
- Apple's old search (`itunes.apple.com/search`, no key) finds albums and songs with their links. Asked for playlists it
  gave nothing usable. The Apple Music API needs a paid developer membership, and a user's own library a sign-in too.
- sonos-service already queues a container, loads the queue, seeks and plays (`FavouritePlays.queued`), and already
  receives `EnqueuedTransportURI` in events, which is how a room's `favourite` is matched whoever started it.

## 2. The probe (12.0)

A throwaway script on the box, as the relay's probes were, in one room, at a volume the owner picks. Until it has run, what
it answers is an assumption, and is marked as one in the code beside the constant it concerns.

1. Do the three forms of section 1 play as they are? If one is refused, does it with `sid` and `sn` parameters, or with the
   `desc` of an Apple Music favourite? With `EnqueueAsNext` 0 and 1, where do the tracks land?
2. **The play sequence of section 3**, from a playing queue and from playing radio: does removing the earlier tracks disturb
   the one playing, does it take `UpdateID` 0, and what if the queue is edited in the app meanwhile?
3. How long the add takes for a playlist of several hundred songs.
4. The raw `LastChange` after each play: `EnqueuedTransportURI` and its metadata for each type, and for the same playlist
   started **in the Sonos app**. Is it in the first event of a new subscription? Does it stay when paused, stopped and
   after next, and follow the current track when the queue holds two items? The same item twice in a row: is there an
   event? What do `GetMediaInfo` and `GetPositionInfo` return?
5. Whether title, artist and art arrive when the DIDL has only our title, and what an empty title does.
6. The fault for an unknown id, for another country's playlist, and for a full queue (or is it a silent part add?). With
   Apple Music signed out too, only if the owner agrees.
7. A group: a play through a member, and with `members` where the named room was a member. Whose queue is replaced, and
   what a room's queue holds after it leaves.
8. All six play modes: read, set, and which song starts.

The findings go in this section, with no address, account, playlist or household detail.

## 3. Playing an item (12.1a)

`POST /v1/rooms/{room}/item`, a play like `favourites/{alias}` and `stream`: 202, on the coordinator, with the same
`members` and `volume`, stale after 5 s. It is counted as a stream's play is (`counts.accepted` and `wished`), so a
waiting pause gives way to it (ADR-0039) and the relay lets go of the room.

```json
{ "item": { "provider": "apple-music", "type": "playlist", "id": "pl.0123456789abcdef0123456789abcdef" },
  "title": "Dinner", "members": ["kitchen"], "volume": 15 }
```

- **`item`** is a provider, a type and an id; or instead **`link`**, a share link that the service turns into one. Neither
  or both is 400 `invalid-request`. The reasons are fixed (`unknown-provider`, `unknown-type`, `invalid-id`,
  `unsupported-link`) and the input is never echoed.
- **`provider`** is `apple-music` only. **`type`** is `playlist`, `album` or `track`. Spotify has the same shape in SoCo and is
  added when somebody can test it. What a player can play goes into the catalogue with 12.3.
- **Ids are checked by pattern** before anything is built: `[0-9]{1,20}` for albums and tracks, `pl\.[A-Za-z0-9-]{1,64}`
  for playlists.
- **A link** is parsed as a URI: `https`, host `music.apple.com` in any case, no userinfo or port. The store's country and
  the name part are ignored, other query parameters are allowed, a repeated `i` is refused. **The service never fetches
  a link**: nothing goes to Apple.
- **`title`** is optional, cleaned as a stream's is and at most 200 characters. It goes to the speaker and is not in state.
- **It replaces the queue.** A playlist button pressed every day would otherwise make the queue grow without end. Favourites go on
  appending: changing that would change `/v1`.
- **The calls**, under the coordinator's lock as every play sequence is:
  1. `AddURIToQueue` at the end (`EnqueueAsNext` 0, where a favourite sends 1: added next, the old tracks after it would
     follow the new ones); it answers the first added track, N, and how many. None added is a failure.
  2. `SetAVTransportURI` to the coordinator's queue.
  3. `Seek` to track N.
  4. `Play`.
  5. If N is over 1, `RemoveTrackRangeFromQueue` for tracks 1 to N − 1.

  A refusal at 1 changes nothing, so what was playing plays on. A failure at 2 to 4 ends `failed` with its `failedStep`,
  and the old tracks are still there. **A failure at 5 is logged and the command still succeeds**, as the music plays;
  the next item play clears what is left.
- **Time.** The add has a limit of its own, 15 s until the probe says better, on the action: both the run's deadline and
  `SpeakerClient`'s own timeout must allow it. One that times out ends `device-timeout` at `add-to-queue`, is never
  repeated (it may have been applied), and does not count towards marking the speaker offline. The whole command keeps its 30 s.
  While it runs, other commands for the group wait and relative ones may go stale; `docs/API.md` says so.
- **The outcome does not name the item**, as its shape is shared by every service. A failed play's problem has `room` and
  `item` (`<provider>:<type>:<id>`), as a favourite's has `favourite`. A refused add is `unplayable`, as for a favourite;
  a new reason is added only if the probe finds a fault that tells two cases apart.
- **The table lives in `device`**, beside `FavouriteRouting` (`room` may not reach `upnp`), one per provider. The DIDL is
  built with `DidlWriter`, never by joining strings.
- **What it touches:** the sealed `PlaySpec` and its switches (`CoordinatorHold.sendPlay`, `PlayRelay.played`,
  `PlayOutcomes.context`), `DeviceCalls` with its implementations and fakes, `Action`, `Step`, `SonosApiSchemas`, the OpenAPI
  document, and every list in `docs/API.md`, ADR-0039 and `AGENTS.md` that says "favourite or stream".
  **`SonosArchitectureTest.CALLS_ON_A_COORDINATOR` is a list of names: the new method must be added, or the rule
  silently misses it.** Neither pact changes.
- **An id is not a secret**, being what a share link shows, but a `pl.u-` one points to a person's playlist. So no real one
  is in the repo, a test or the probe's findings, and an id is not logged above debug.

## 4. The item in state (12.1b)

`rooms/{room}` gains **`item`**: `{provider, type, id}` or null, beside `favourite` and by the same rule: what the room is loaded
with, whichever app started it, whatever the transport state.

- **It is read by a tolerant parser, not by comparing addresses.** The speaker may answer with `?sid=204&flags=…&sn=…` where
  we sent none, or a track as `x-sonos-http:`. The address is split at `?`; a `sid` other than 204 is null; the leading
  key is ignored; `%3a` is read in either case; then a type and an id matching section 3's patterns must be all that is
  left. The answer is built from those two, so no other part of the address (the account's serial, say) can reach it.
- A room playing an item we started names no `favourite` even if a favourite is the same playlist, unless the addresses
  are equal, as today.
- **A full read does not carry the address.** After a restart `item` is null until the speaker's first event that has it. If
  an event is lost, it can show the previous item until the next one. So a client must not take it as proof that a play
  worked; `docs/API.md` says so.

## 5. Shuffle and the deck (12.1c, 12.2)

**`shuffle`**, true or false. After the queue is loaded, the mode is read (`GetTransportSettings`) and the one with the
same repeat and the asked shuffle is set (`SetPlayMode`), from a fixed table of Sonos's six modes (`SHUFFLE` includes
repeat; without it is `SHUFFLE_NOREPEAT`). An unknown mode sets nothing and is logged. With shuffle on, the seek goes to
a random one of the added tracks, or every play would start with the playlist's first song. The mode stays for later plays, and
a play that leaves `shuffle` out inherits it, so a button that cares sends it.

**A button** is one call with the item in its body. It lights up from `sonos_room_<room>_item`, holding `<provider>:<type>:<id>` or
empty, checked against section 3's patterns before it is sent, as it is not a resource key. `companion/README.md` says how to
turn a share link into a button.

- Make the new variables from the adapter's `/v1/variables` straight after the release. A missing one is harmless to the deck, but
  **the nightly backup fails while one is missing**. A Companion import replaces every variable, so export first.
- It is the eighth variable per room, so the most rooms falls from 35 to 31 (`DeckLayout.MAX_VARIABLES`). Update that,
  `companion/variables.txt`, the template, PLAN's variable table and `AGENTS.md`.

## 6. The music service (12.3, outline)

One service, `music-service`, a provider each for Apple Music and Global Player. It answers "what can I play?" and plays nothing; the
services still never call each other. It holds **the owner's list**: entries with a key, a name, art and how each kind
of player plays it (an item; or for Global Player the Sonos favourite, the only known way that keeps Calm free of
adverts). Clients then keep an entry's key, not a Sonos favourite's. Its plan settles the search, where the list is edited,
what a deck button keeps when the entry behind it changes, and how a player says which providers it can play.

## 7. Tests that matter

- the table both ways, for every type: build, then read back; the same item with and without `?sid=&flags=&sn=` reads the
  same; another service's `sid`, an unknown type and an id that breaks the pattern read as null;
- every link form of section 1; a wrong host, `http`, userinfo, a port, a look-alike host, a repeated `i`; an id with `%`,
  `"`, `<`, a newline or 21 digits;
- the exact calls in order, with N = 1 and N over 1; a refusal at each step leaves what section 3 says; a failed clean-up
  still succeeds; an add that times out is not repeated and does not count against the speaker; none added;
- `members`, `volume`, staleness, `superseded` by a waiting pause's rule, and the relay letting go;
- a favourite's and a stream's calls are exactly what they were;
- all six play modes, with shuffle asked on, off and not at all;
- no account serial, link or title in state, logs, problems or `toString`.

## 8. For the owner

1. ~~Is Apple Music added in the Sonos app?~~ Yes (2026-12-26).
2. A share link for two or three playlists for the deck.
3. The probe, when home: about five minutes of music in one room, its queue replaced.

## 9. Left out

Adding to the queue instead of replacing it (a favourite does that, and an optional field can come later), Apple Music radio, a
playlist that isn't shared, Spotify, and anything that needs an Apple developer account.
