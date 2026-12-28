# Step 12.3: the music service

Part of step 12 (`docs/STEP-12.md`), which gives sonos-service the **item**: a provider, a type and an id. This is the service that
hands items out. The owner uses music every working day, and liminal will wake them with it (owner, 2026-12-26: "build
music-service right"), so the first rule is about what happens when it is not there. **Reviewed adversarially through two lenses
(design and failure; codebase, security and operations) on 2026-12-26; the findings are folded in.**

## 1. The rules

1. **Nothing that plays needs the music service at that moment.** A client keeps the item beside the entry's key and sends it
   straight to the player. The service being down costs search and edits, never a button or an alarm.
2. **It plays nothing, and calls no other home service.** Clients combine (CLAUDE.md, "Services never call each other").
3. **Nothing outside sonos-service depends on Sonos favourites** (owner, 2026-12-24).
4. **An outage at Apple changes nothing already in the list.** The list holds what is needed to play and to show a name.
5. **No login, token or developer account is held here**, for any provider. The accounts are the ones in the Sonos app.
6. **No adverts on Calm and Classic FM**, as the owner hears them today. A route that brings adverts is not used without them saying so.
7. **No tie to Sonos that can be avoided** (owner, 2026-12-26: "I don't like the coupling to Sonos", "that was the point").

## 2. What is known (2026-12-26)

- **Apple's public lookup and search** (`itunes.apple.com/lookup` and `/search`, no key) answer for albums and songs: name, artist,
  art, link; several ids in one lookup. **Without a `country` they mean the US**: of 12 UK album ids, none was found without it and all
  with `gb`. They refuse a playlist's id. The body is JSON sent as `text/javascript`, cacheable for a day. Apple's documentation
  gives about 20 calls a minute, subject to change. It is a documented public API, used within its limit; the builder reads its terms again
  and the ADR records them, art included.
- **Playlists can't be searched** without a developer account: they are added by link. A playlist's page has a title and a picture, but
  reading it takes a redirect, 500 KB and an HTML parser, so it is left out: the entry has a name already. It can come later.
- **A Global Player station has a fixed number on Sonos**: its favourite is `x-sonosapi-stream:global_svc_<n>?sid=279&flags=8292&sn=<n>`.
- **The favourite carries no login.** Global Player on the owner's Sonos is signed in to no account (owner, 2026-12-26, from the Sonos app; the
  speaker's own list says `Anonymous`). So the owner's paid plan, Classic FM Plus, plays no part on Sonos, and the lack of adverts has another cause.
  Global lists Plus for its apps and website, Alexa, Apple TV, CarPlay and Android Auto, not Sonos. So the number alone should sound the same as the
  favourite. The probe found that both resolve to the same stream (section 7).
- **Global offers no sign-in that a service could use**: no public API or developer programme was found (2026-12-26), and its subscription terms
  forbid sharing a login, automated extraction and getting round its access controls. So nothing here imitates its app, and another make of speaker gets
  these stations only as Global supports it.
- BBC Sounds' favourites carry a descriptor with a part per household, so its stations too play only as favourites.
- The relay (ADR-0037) hides cut lines only for stations that are favourites today.
- Companion (source of 5.1.3, and of the HTTP module 3.2.0; not yet tried here): a variable inside a JSON body is filled in before the
  body is parsed, and **a custom variable loses its value at a restart unless "Persist value" is ticked**.

## 3. sonos-service learns stations (12.3a)

- The item gains `global-player`, type `station`, id `global_svc_[0-9]{1,6}`.
- **A station plays by its number, with no favourite** (section 7): the address and the metadata are built from the
  id, as an Apple Music item's are. No `sn` is needed.
- **The relay takes these stations too, or the owner loses what hides the cuts.** Today it knows a station by its favourite. What it has learned
  (the stream's address, the verdict, the quiet spells) moves to a station's own identity, **service 279 and number** (read strictly: the account's `sn`
  and the `flags` differ between what is browsed, sent and reported, so never the whole address), which the favourites of a station share. So a station
  learned from the one is ready for the other, and two favourites under different accounts share one learned address. The **way back stays per favourite**:
  the relay address still names the favourite and its version, and the room is given that favourite back, so a favourite's play is unchanged. A room's
  count of commands is per room already. An **item** has a relay name of its own, `/radio/global_svc_<n>`, which says all it takes to give a room its
  station back after a crash (nothing to be "cleared"); a request for it serves only a station already learned, and starts nothing. This is most
  of 12.3a, and it gets two review lenses. **A station is not offered as an item until the relay takes it.**
- There is no fallback through a favourite: the station played by its number (section 7).
- A station that no favourite lists is learned from a speaker found playing it, whoever started it (the strict read),
  as a favourite's station is; a favourite of the station still goes first. The way back is then by number. For both
  kinds, only a room this service played it in is moved to the relay (STEP-11 section 9).
- How it plays is a detail inside sonos-service: clients name the station.
- `shuffle` is ignored for a station. Its `title` is used, as any item's: without a favourite the Sonos app would show
  the id. The order is the caller's title, else the name of a favourite of the station, else the id; every later load of
  the same music keeps it (after a restart, the favourite's name or the id). A failed play's problem names `item` as
  well as `favourite`.
- State's `item` names a station however it was started, through the relay too, beside `favourite`.
- **A favourite in the catalogue gains `item`**, or null: the item its address names, so a station's id is found there
  (an Apple Music favourite of a playlist or album has one too). The catalogue also says what the player can
  play: `items: [{provider, types}]`.

**As built (12.3a).** As above. `POST /v1/rooms/{room}/item` takes a station, the catalogue says `item` for a favourite
that names one and `items` for what can be played, and the admin Music page lists those stations with the lines to copy.
The speaker checks of a station played through the relay are still to be made on the box.

## 4. music-service (12.3b, 12.3c)

A fifth app on the starter, port 8785. It has the shape of every service: a new resource kind, no new convention. An ADR records why a service
without a device has it. It gets **no firewall rule** until a client off the box needs one (liminal's containers will be the first).

**The owner's list**, `music/music.yaml`:

```yaml
entries:
  calm:   { name: Calm,   item: { provider: global-player, type: station, id: global_svc_374 } }
  dinner: { name: Dinner, link: "https://music.apple.com/gb/playlist/dinner/pl.0123456789abcdef0123456789abcdef", shuffle: true }
```

- The key is a `ResourceKey`, and is the entry's identity. `name` is required. Exactly one of `item` and `link`. `shuffle` is optional, and an
  error on a station. At most 200 entries; how many the deck shows is the deck's own limit.
- **Changes are picked up without a restart.** It is read every few seconds, and new content is used only when two reads running are the
  same, so a half-saved file is not taken.
- **A wrong file changes nothing while running**: missing, empty, no `entries`, a repeated or unknown key, or one wrong entry, and the last good
  list stays. An empty list is written `entries: {}`.
- **`library/home` says how the list stands**: `list` is `ok`, `stale` (the file is wrong, the last good list is served) or `incomplete`
  (no right file since the start: the right entries of the latest wrong file, and any already served that it lacks or has wrong,
  so nothing is removed; decided 2026-12-27), with `problems: [{line, key, reason}]` from a fixed
  list of reasons and never the file's text.
- **A client treats an entry as removed only when `list` is `ok`.** Otherwise a missing entry means "not known", and it keeps its copy.
- **A wrong file never makes the service unhealthy** (ADR-0016): that would roll back a whole release for a typing mistake. It shows in
  `library/home`, in one WARN per change, and on the admin page.
- It is read with SnakeYAML's `compose` into nodes, never objects, which gives every mistake its line and keeps `id: 1440857781` as text.
  A regular file of at most 64 KB, no aliases, nesting of at most 10, one document; repeated keys are our own check, as `compose` allows them. The
  loop that reads it has a liveness check.
- It is a file because there is no login yet, so no write API (CLAUDE.md, out of scope for v1).

**The item's patterns and the share-link parser are platform-core's** (`media`), used by sonos-service, music-service and
deck-adapter. How an item becomes a speaker's address stays in sonos-service.

**The API.**

| Endpoint | What |
|---|---|
| `GET /v1/state`, `/v1/events`, `/v1/entries/{key}` | `entries/{key}`: `{id, online, name, item, shuffle, artist, art}`. `id` is made from the key, `online` is true, the last three may be null (`art` always: no art, below); one taken out is `gone`. `library/home`: `{id, online, list, problems, entries}`. A changed list also sends `catalogue-changed` |
| `GET /v1/catalogue` | the entries, and the providers with what each can search |
| `GET /v1/search?provider=&type=&q=` | `album` or `track`, at most 25, each with its item, name and artist. A share link as `q` answers with its item |

- **No artwork** (decided 2026-12-27; the owner can reopen it). Apple's terms do not clearly allow our use
  (ADR-0042), so step 12.3c.2 is not built: `art` stays null and music-service has no art endpoint. The picture of
  what a room is playing still comes from the speaker, through sonos-service.
- **No commands.** The starter is not changed: the service supplies an executor and a projection that refuse everything, and an ArchUnit rule
  keeps `CommandQueues` out of everything but `config`.
- **`music.country`** (two letters, `gb` here) goes on every call. A link's own country is ignored. It is **optional**
  (corrected 2026-12-27: a new required key would stop the service at a release, ADR-0023). Without it nothing calls
  Apple: the catalogue offers no searchable type, `artist` stays null, and search answers 503 `source-unavailable` with
  a detail that names the key.
- **Apple's limit is protected.** `search` needs a valid `X-Client-Id`, as the event stream does, or any web page open on the LAN could spend it.
  At most 15 calls a minute, one at a time, 5 s and 1 MB each: 10 for searches, 5 for the list's own names, which are asked for many ids at a
  time. A search waits at most 2 s for its turn, then 503 `busy`. Equal searches share an answer kept for a day; 200 are kept. When Apple doesn't answer it
  is 503 `source-unavailable`, a new problem type; nothing else is touched by it. What Apple said is kept in memory only.
- **Only a compiled-in host is called**: `itunes.apple.com`, HTTPS, no redirects, no proxy. A link chooses neither
  host nor path. The client is the JDK's through platform-core's `DeadlineExchange`.
- `q` is 1 to 100 characters, trimmed, no control characters. It is the owner's private business: no term, link or id is logged above debug.

Packages: `library` (the file and the list), `provider` (the interface: which types, whether it can search, look up by id), `apple` (the only one that
may use `java.net.http`), `api`, `config`. Spotify or BBC Sounds is one more class and one more row in a player's table.

## 4a. From an entry to a play

For `{"name":"Dinner","item":{…},"shuffle":true}` a client sends the player:

```json
{ "item": { "provider": "apple-music", "type": "playlist", "id": "pl.…" }, "title": "Dinner", "shuffle": true,
  "members": ["kitchen"], "volume": 15 }
```

- `item` is copied as it is. `title` is the name, optional. `shuffle` is sent only when the entry's is not null.
- **`members` and `volume` are the client's own**, never in the list: they belong to the room and the occasion.
- The client saves the item, name and shuffle beside the key and plays from that copy. When an entry is removed it keeps the copy until its user
  chooses again: **an alarm still rings.** Changing the item under a key is how every client is moved.

## 5. The clients

**The deck (12.3d).** `deck.variables.music-entries` (optional, none by default) names the entries the deck shows, as it does rooms.
`deck.music-url` blank means no third stream. For each entry deck-adapter pushes:

- `music_<key>_name`: the label, cut to 40 characters;
- `music_<key>_item`: `<provider>:<type>:<id>`, the form of `sonos_room_<room>_item`: the button lights when the two are equal, not empty, and the room plays:
  `$(custom:sonos_room_<room>_item) == $(custom:music_<key>_item) && $(custom:sonos_room_<room>_playing) == 1 && $(custom:music_<key>_item) != ''`
  (without the last part a blank key lights up while the radio plays, as `"" == ""`);
- `music_<key>_play`: a body part, `"item":{…}`, then `,"title":"<name>"` when the name is harmless, then
  `,"shuffle":true` or `false` when the entry says so. The name is the title only if, trimmed, every character is a
  letter or digit of any language, a space or one of `' - & . , ! + ( ) : /` (no surrogate pairs) and it is at most
  200 long; otherwise there is no title, never a cleaned-up one (of the name the deck receives: the music service has
  already cleaned the file's of control and direction marks and `$(`, and the deck cleans what it is served again). So nothing in it needs escaping inside Companion and
  none of it can name a Companion variable. Written by the JSON mapper from checked
  values, never cut.

**The label and the play body never disagree.** The three are one ordered set in the adapter's push book. `_play` is emptied first, then `_name` and
`_item` are sent, and the new `_play` only after both were taken, when that is needed: the name or item really changes, a request's result is unknown
(a timeout, an interrupt), Companion is back after being down, a missing or parked variable is there again, or the adapter has just started. A request
that fails stops the set there, to be retried from there; a newer change replaces the rest and starts with the empty `_play` again. A removal empties
`_play` first too. So a key pressed in between does nothing, never the wrong thing, also after a stop in the middle. **The periodic resync empties
nothing**: a set Companion took as wanted is sent again as it is. At a stop, every set whose `_play` the adapter has emptied (or
may have: an unknown result counts) and not yet refilled is finished first, those nearest to done first, in at most half the shutdown budget, whether
or not a failure interrupted it or Companion went away since; a set never touched stays untouched, one with a missing variable is passed over, and a
removed entry is done with its `_play` empty. An adapter that starts while music-service is away writes nothing of an entry, so saved values stay. Accepted: values
changed in Companion behind the adapter's back (an old backup imported) may not match for the moment until the re-send is through.

As built (12.3d):

- Both keys are optional, and `music-url` has no default, so an existing `config.yaml` adds no stream and no variable.
  Entries without a URL are refused at start-up.
- With a URL the deck also writes `music_online`, `music_link` and `music_sync_ts`, as for the other services. The
  watch does not look at `music_sync_ts`: a missing music service is never an alert of the deck's.
- An entry is emptied when it is absent or `gone` while `library/home` says `ok`, at start-up too: that includes a
  configured key the list has never had.
- An entry is written only when it can be read whole (name, item and a `shuffle` that is true, false or null). One
  that cannot, a provider the deck does not know for instance, is left as Companion holds it, on an `ok` list too.

**The button calls sonos-service directly**, as every button does: `POST /v1/rooms/<room>/item` with `{$(custom:music_dinner_play),"volume":15}`.
Changing what a key plays needs nothing in Companion. **A new key on the deck** needs a line in `config.yaml`, its three variables made in
Companion straight away (or the nightly backup fails), and an adapter restart.

- **"Persist value" must be ticked on these**, or a Companion restart empties them. The template sets it and `companion/README.md` says so.
- An empty variable makes the body invalid, and Companion sends nothing: nothing wrong plays. The empty label is the sign.
- No variable is ever cleared because the service is away, restarted, or not `ok`.
- To prove on the real Companion first: the body above plays, and a persisted value survives a restart. If not, the button carries the item
  itself and the entry gives only its name.
- Three variables an entry and three fixed ones count towards the 256 (`DeckLayout`). `ServiceName` is used as a two-way choice in five places; those
  become exhaustive switches.

**admin-app (12.3e)** gets a Music page: the list (with no pictures of its own, section 4), what is wrong with the file, the stations sonos-service can play, and a search box.
Stations and results show the lines to copy into `music.yaml`. The box is a GET form, no script: the CSP becomes `form-action 'self'`, the template rule
allows exactly that one form, and ADR-0022, ADR-0029 and `AGENTS.md` are amended with it.

**As built (12.3e, `/music`).** The stations on the page are those the Sonos favourites name (added with 12.3a). The third service is
`admin.music-url`, `http://127.0.0.1:8785` unless set, and blank turns it off (no page content, dot or card); it has a dot and a card from its health, as
the deck adapter has. **Only the owner's own page spends Apple's budget:** the search runs only when `Sec-Fetch-Site` is absent, `same-origin` or `none`;
otherwise the box is filled in and nothing is searched, so another website's image or frame costs nothing. With `music.country` unset (the catalogue's
`apple-music` provider offers no search) the page says that is why, a share link included, and asks for no search. The search has 8 s, longer than
music-service's 2 s turn and 5 s call together; every other read keeps 2 s. The lines to copy are one entry each, every value double-quoted, under a
suggested key that clashes with none served, faulted or already suggested; a share link's name is left empty for the owner to write. Music-service's
problems are told apart by the problem `type` alone, and the term is in no log above DEBUG, in no exception message and in no request but
music-service's own.

**liminal** later offers the list as its sounds, and rings from its own copy. That is a change in its repo after its go-live, not part of this step.

## 6. The PRs

| PR | What | Needs |
|---|---|---|
| 12.3a | Stations as items in sonos-service, through the relay; `item` and `items` in its catalogue | 12.1b |
| 12.3b.1 | The module: the file, list, state, events, catalogue, OpenAPI, ADR, CI and PIT entries. Not in compose yet | 12.1a (the item in platform-core) |
| 12.3b.2 | The image, compose, the four scripts and their tests, SETUP. No Java | 12.3b.1 |
| 12.3d | The deck follows the list | 12.1c, 12.2, 12.3a, 12.3b.1, the Companion checks |
| 12.3c.1 | Apple's search and names | 12.3b.1 |
| 12.3c.2 | Art: **not built** (decided 2026-12-27, section 4; the owner can reopen it) | 12.3c.1 |
| 12.3e | The admin page | 12.3c |

12.3b.1 is foundational: two review lenses before it opens. In `<modules>` music-service comes after deck-adapter and admin-app, whose pacts it verifies.

A key for a **station** works only from the release that has sonos-service take stations as items (12.3a's second part, in the same release as 12.3d).

**What 12.3b.2 must get right:**
- compose mounts the **directory** `./music` read-only: a single-file mount keeps the old file after an editor replaces it. A YAML merge
  replaces a list, so the service's `volumes` repeats the `config.yaml` mount; `compose.test.sh`'s parity check allows this one difference.
- **`deploy.sh` stops before changing anything** if the folder is missing and music-service is being deployed: left to `up -d`, it would roll all five apps
  back. A missing file is allowed. `music.example.yaml` is committed; `music/` is ignored by git and Docker.
- `backup.sh` takes `music.yaml` if there is one; the restore steps put it back.
- `release.sh`'s one "app a tag may lack" becomes a list worked out from the tag's compose file, tested for a tag before admin-app and one before this.
- All new config keys are optional (ADR-0023). Five apps at 512 MB are a 2.5 GB ceiling.

## 7. Added to the speaker probe (12.0)

**Run on 2026-12-27**, a station played by its number, direct and not through the relay.

- It plays with no `sn`: `x-sonosapi-stream:global_svc_<n>?sid=279&flags=8292`, with DIDL whose item id is
  `10092064global_svc_<n>` and whose `desc` is `SA_RINCON71431_`.
- The speaker **reports it back** as `?sid=279&flags=40&sn=<n>`: it rewrites `flags` and adds `sn`. So identity is the
  number, never the whole address.
- The media metadata keeps our title. The track metadata's title is only the last part of the stream address, with the
  song in `streamContent` and no art.
- It resolves to the same untokenised stream address as the household's favourite of that station.

**The advert check is no longer a condition for 12.3a.** It was to compare, by ear over several advert breaks, a
station played by its number with the same station's favourite. Both lead the speaker to the same stream address, so
listening cannot tell them apart and would decide nothing about which way to play it.

### Companion 5.1.3: from the source, still to be seen on the box

Read on 2026-12-28 at `bitfocus/companion` v5.1.3 and `bitfocus/companion-module-generic-http` v3.2.0 (the template
names no module version, so look at the installed one). **Both hold.**

**A variable inside the JSON body.** The body is a text field with `useVariables: true` (the module's `src/fields.js`,
lines 11 to 19), so Companion fills variables in before the module sees it (`companion/lib/Variables/Util.ts`, lines
103 to 104, and `parseVariablesInString` from line 196, which replaces only the `$(…)` itself). The module then runs
`JSON.parse` on the result (`src/index.js`, line 83) and sends it (line 161). Quotes and braces arrive as written.

- **Empty variable:** the text is `{,"volume":15}`, the parse fails, the module logs "Malformed JSON Body", marks the
  connection with an error and **sends nothing** (lines 84 to 91).
- **No such variable:** it is replaced by `$NA` (`shared-lib/lib/Variables.ts`, line 1; `Util.ts`, lines 259 and
  265), so the text is `{$NA,"volume":15}` and the same happens.

**A persisted value through a restart.** With "Persist value" on, every set writes the value as the variable's default
(`companion/lib/Variables/CustomVariable.ts`, lines 552 to 560) and into the database at once
(`companion/lib/Data/StoreBase.ts`, lines 700 to 706); the HTTP API sets it by the same path
(`companion/lib/Service/HttpApi.ts`, line 605). At start-up each variable takes its default (`CustomVariable.ts`,
lines 275 to 281). Without the tick the default stays empty, so the value is lost. **An import of custom variables
takes the file's defaults** (lines 292 to 300), so importing the template empties them.

**The one-minute check (owner).** Once the deck release has pushed a real entry, here `dinner`, an Apple Music playlist. A **station** key needs the
release that also has sonos-service take a station as an item (12.3a's second part, which goes into the same release):

1. Give a spare key the action `sonos` POST `/v1/rooms/<room>/item` with the body
   `{$(custom:music_dinner_play),"volume":15}` and the `X-Client-Id` header. Press it: the room plays it.
2. Stop the adapter's container, so that nothing can write the value again:
   `docker stop $(docker ps -q --filter name=deck-adapter)`. Note the id it prints. Left stopped for more than 300 seconds the watch alerts, as it
   should.
3. `sudo systemctl restart companion`, then `curl -s --retry 10 --retry-delay 2 --retry-connrefused http://127.0.0.1:8000/api/custom-variable/music_dinner_play/value`.
   The value is still there.
4. `docker start <id>`.
5. While a radio favourite plays in the room, a spare key with the feedback of section 5 for an entry that has no item stays dark. Delete the spare key.

## 8. Tests that matter

- the file replaced, broken, half-saved, emptied, deleted and put back while running, and a restart with each: the right list, `list` and one
  event per real change; an entry removed while `ok` empties its variables, and **no other case clears one**, in the adapter's tests as in the service's;
- Apple slow, down, answering rubbish, too much, or a redirect: the list, state and other endpoints are untouched; the two budgets apart;
- a search without `X-Client-Id` is refused; no link reaches a host or path of its own choosing;
- a station by its number: direct, learned, moved to the relay, handed back, and state naming it throughout; the same station as a favourite and as an item
  shares what was learned; a favourite's calls are exactly what they were;
- the adapter with the music service missing from the start, lost, and back.

## 9. For the owner

1. A file on the box, edited over SSH, is how the list is kept to begin with. A page that adds an entry needs a login first.
2. Keep the two Classic FM favourites in the Sonos app: the existing buttons use them.
3. Before the release that has 12.3b.2: make the folder and file on the box. After it: make the image package public, once.
