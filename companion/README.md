# companion/

What the Bitfocus Companion on the box needs from this repository. Companion itself is not containerised and is not
managed here (`docs/SETUP.md` covers its install); this folder holds a **placeholder** template and the list of
variables the deck adapter writes.

| File | What it is |
|---|---|
| `variables.txt` | Every custom variable name `deck-adapter` writes for `config.example.yaml`'s `deck.variables`, sorted, one per line. A test (`CompanionFilesTest`) fails, and prints the expected content, when it differs. To regenerate: `./mvnw -pl deck-adapter -am test -Dtest=CompanionFilesTest -Dcompanion.write=true -Dsurefire.failIfNoSpecifiedTests=false`. |
| `home-control.companionconfig` | A Companion export (plain JSON, export format version 12) holding **only** two Generic HTTP connections and the custom variables above. No pages, buttons, triggers, surfaces or settings. |

The template uses the placeholder names of `config.example.yaml` (`lounge`, `lounge_relax`). On the box the variables
carry the real room, zone and scene keys; see "Variables on the box".

**The real export never enters this repository.** A real Companion export holds the real names and the Stream Deck's
serial number. Export from Companion's web UI to the private backup (PLAN section 9) after every change, and keep it
out of this folder (a test scans `companion/` for surface, serial and user-configuration keys).

The template was built from Companion's source (tag `v5.1.3`) and the Generic HTTP module's configuration, not
exported from a running Companion. Its first import on the box is a hardware check in `docs/STEP-5.md` (5d).

## Import

1. The **Generic HTTP** module may need installing from Companion's module store first; do it before the import
   if the module is not listed.
2. In the web UI (port 8000), open **Import / Export** and load `home-control.companionconfig`.
3. On the **Full import** tab tick **connections** and **custom variables** and nothing else, then choose
   **Import, Preserving unselected components**. Never use **Full Reset then Import**: it resets every section,
   buttons and surfaces included.

An import **replaces** each ticked section: the existing custom variables are wiped first (so are the connections),
and any button action that used an existing connection loses it. Import on a fresh Companion, or take an export first.

Companion's bind address stays `127.0.0.1` (PLAN O11): its HTTP API has no authentication.

The two connections are `sonos` (base URL `http://127.0.0.1:8781`) and `hue` (`http://127.0.0.1:8782`). Their
`lastUpgradeIndex` is `-1`, so the module fills in its own defaults (certificate checking, parser, authentication)
the first time it starts them.

## Variables on the box

The template has the placeholder variables. The real ones depend on the box's `deck.variables`: create them from the
adapter's own list, `curl -s http://127.0.0.1:8783/v1/variables` (names and push status, never values; a name that
reads `missing` has no Companion variable yet), or import the template and add the real ones by hand. The adapter
picks up a variable created later at its next resync, within a minute. All variables are text with an empty default;
the adapter writes them.

### The music list's variables

With `deck.music-url` set, each entry in `deck.variables.music-entries` has three variables:
`music_<key>_name` (the label), `music_<key>_item` (`<provider>:<type>:<id>`) and `music_<key>_play` (the part of a
play request's body: the item, the entry's name as `title`, and `shuffle` when the entry says so). The name is the
title only when it is made of letters and digits of any language, spaces and `' - & . , ! + ( ) : /`, and is at most
200 characters; any other name, an emoji or a quote in it included, gives a body with no title (the Sonos app then
shows the name of a favourite of a station, else its id). **Tick "Persist value" on these three** (the template does): without it a Companion restart
empties them, and they stay empty until the music service answers again. Nothing else needs the tick.

The adapter never empties them because the music service is away, restarted or reading a wrong file. It empties all
three only when the entry has left a list that is right. So that a key never shows one thing and plays another,
`_play` is also emptied for a moment whenever the entry changes (and when the adapter cannot know what Companion
holds): it is emptied first, then the label and item are sent, then the new `_play`. A press in that moment does
nothing. **An empty label therefore means the key has nothing to play**: the
entry is not in `music.yaml`, or its variables were made or imported while the service had no right list. Its button
then sends nothing (Companion reports a malformed body on the connection).

## Buttons

The template has no buttons: the layout is the owner's decision (below), and the real buttons are made in the UI.
Every button action follows one shape:

- Action **POST** of the Generic HTTP connection (`sonos` or `hue`).
- URL: the path only, starting with `/v1/` (the connection's base URL is put in front of it). The paths are in each
  service's `openapi.json` and in `docs/API.md`.
- Body: empty or `{}`. Content type `application/json`.
- Header: `{"X-Client-Id":"deck"}`. The module has no connection-level headers, so every action carries it. The id
  must be a valid key (the services label anything else `invalid`), and the deck's failures (`deck_last_error`) are
  found by it.

### A share link as a button

In Apple Music choose **Share**, then **Copy Link**, on an album, a song or a playlist (your own playlist needs
sharing first, or it has no link). The button's action is `sonos` **POST** `/v1/rooms/lounge/item` with the
`X-Client-Id` header as above and the link in the body:

```json
{"link": "https://music.apple.com/gb/album/a/1234567890"}
```

The same button can name the item instead, which is also what the feedback compares with: in a link
`.../album/<name>/<id>` the id is the last part and the type `album`; `.../playlist/<name>/pl.<id>` is a `playlist`
(the id includes `pl.`); a link ending `?i=<id>`, or `.../song/<name>/<id>`, is a `track`.

```json
{"item": {"provider": "apple-music", "type": "album", "id": "1234567890"}}
```

The body also takes `members` and `volume`; see `docs/API.md`.

### A music list entry as a button

The button plays what the list says now, so changing the entry changes the button with nothing to do in Companion. Show
`$(custom:music_dinner_name)` as its text. Its action is `sonos` **POST** `/v1/rooms/lounge/item` with the
`X-Client-Id` header as above and this body (the outer braces and `volume` are yours; add `members` the same way):

```
{$(custom:music_dinner_play),"volume":15}
```

It is lit while the room plays it: **Variable: Check boolean expression** with
`$(custom:sonos_room_lounge_item) == $(custom:music_dinner_item) && $(custom:sonos_room_lounge_playing) == 1 && $(custom:music_dinner_item) != ''`.
The last part keeps a blank key dark: both items are empty while the radio plays.
A station's key needs the release with stations by number.

The other form, should the first not work on the box (`docs/STEP-12B.md` section 7): the button carries the item
itself, as in "A share link as a button", and the entry gives only its name.

```json
{"item": {"provider": "apple-music", "type": "playlist", "id": "pl.0123456789abcdef0123456789abcdef"}, "volume": 15}
```

### Feedbacks

Companion's own feedbacks read the variables; nothing polls.

- **On, playing or active**: the internal feedback **Variable: Check value** on the matching variable
  (`$(custom:sonos_room_lounge_playing)` equal to `1`, `$(custom:hue_zone_lounge_on)` equal to `1`,
  `$(custom:hue_scene_lounge_relax_active)` equal to `1`). Show a value as text with `$(custom:<name>)` in the
  button text, for example `$(custom:sonos_room_lounge_volume)`.
- **Muted**: `sonos_room_<key>_muted` is `1` while that room's own speaker is muted (or a mute has just been sent and
  the speaker has not reported yet), else `0`. A mute key uses **Variable: Check value** on
  `$(custom:sonos_room_lounge_muted)` equal to `1`; its press action is `sonos` POST
  `/v1/rooms/lounge/mute/toggle`, which the service decides on the speaker when it runs, so quick presses flip once
  each. It mutes that room only, never the rest of its group.
- **A favourite is playing**: `sonos_room_<key>_favourite` holds the key of the favourite the room is loaded with,
  or is empty, so a button for one favourite uses the internal feedback **Variable: Check boolean expression** with
  `$(custom:sonos_room_lounge_favourite) == 'radio_one' && $(custom:sonos_room_lounge_playing) == 1`. The key is set
  whichever app started the favourite, and while it is paused too, so the playing check is yours to add.
- **An Apple Music item is loaded**: `sonos_room_<key>_item` holds `apple-music:<type>:<id>`, or is empty, so a
  button for one album, playlist or song uses **Variable: Check boolean expression** with
  `$(custom:sonos_room_lounge_item) == 'apple-music:album:1234567890' && $(custom:sonos_room_lounge_playing) == 1`.
- **A play/pause toggle for one favourite**: the button's press action is the internal **Logic: If expression**
  (Companion 4 and later) with the same expression: when true, run a `POST /v1/rooms/lounge/pause` action (idempotent), else a
  `POST /v1/rooms/lounge/favourites/radio_one` action. Both go through the `sonos` connection with the
  `X-Client-Id` header as above. The variable changes only when the speaker's event arrives, so a second press made
  before that replays the favourite instead of pausing it; leave a moment between presses.
- **Grey when a service's data is stale**: the internal feedback **Variable: Check boolean expression**
  with the expression `$(internal:time_unix) - $(custom:sonos_sync_ts) > 90` on every Sonos key, and the same with
  `hue_sync_ts` on every Hue key. The sync timestamp only advances while the adapter's stream to that service is
  fresh, so the key greys within about 95 seconds of the adapter, the stream or the service stopping, and the
  buttons still work. A timestamp that was never set reads as 0, so the keys start grey. Never put this rule on
  `*_link`: it reads `offline` at once.
- **The status key**: text from `deck_last_error` (a short failure text, empty when all is well) and the
  `sonos_online`, `hue_online`, `sonos_link` and `hue_link` values; it goes red when
  `$(internal:time_unix) - $(custom:deck_sync_ts) > 90`, which means the adapter itself has stopped.

## Dials (Stream Deck +)

A Stream Deck + has push-and-turn dials. On a dial's button turn on Companion's rotary actions, then give it a
rotate-left, a rotate-right and a press action, with the shape in "Buttons" above (the `lounge` keys are
placeholders).

| Dial | Rotate left | Rotate right | Press | Shows |
|---|---|---|---|---|
| Sonos volume | `sonos` POST `/v1/rooms/lounge/volume/down` | `sonos` POST `/v1/rooms/lounge/volume/up` | `sonos` POST `/v1/rooms/lounge/mute/toggle` | `sonos_room_lounge_volume` |
| Hue brightness | `hue` POST `/v1/zones/lounge/brightness/down` | `hue` POST `/v1/zones/lounge/brightness/up` | `hue` POST `/v1/zones/lounge/toggle` | `hue_zone_lounge_brightness` |

For the two brightness actions send the body `{"transitionMs":800}`. 800 ms is the longest the service takes and is
the recommendation, **untested on hardware until the dial check** (`docs/STEP-10.md` section 6). Add `"step"` to the
body for a coarser or finer turn (1 to 100; the service's default is 5). Quick turns merge in the service, and the
bridge takes one call a second, so the lights move in steps. Turning down never switches them off; press for that.

## Proposed layout (for the owner to confirm)

A Stream Deck Mini has six keys (2 by 3). This is a proposal only; it is confirmed or changed on the hardware (5d),
and then the real buttons are made in the UI and exported to the private backup. Keys, rooms and scenes below are the
placeholders of `config.example.yaml`.

**Home page**

| Key | Action (service, method and path) | Feedback |
|---|---|---|
| Sonos play/pause | `sonos` POST `/v1/rooms/lounge/playpause` | lit while `sonos_room_lounge_playing` is `1` |
| Hue toggle | `hue` POST `/v1/zones/lounge/toggle` | lit while `hue_zone_lounge_on` is `1` |
| Scene | `hue` POST `/v1/scenes/lounge_relax/recall` | lit while `hue_scene_lounge_relax_active` is `1` |
| Sonos page | go to the Sonos page | shows `sonos_link` |
| Hue page | go to the Hue page | shows `hue_link` |
| All off | `hue` POST `/v1/bridge/home/all-off` | none |

**Sonos page**

| Key | Action | Feedback |
|---|---|---|
| Play/pause | `sonos` POST `/v1/rooms/lounge/playpause` | lit while playing |
| Next | `sonos` POST `/v1/rooms/lounge/next` | none |
| Previous | `sonos` POST `/v1/rooms/lounge/previous` | none |
| Volume up | `sonos` POST `/v1/rooms/lounge/volume/up` | shows `sonos_room_lounge_volume` |
| Volume down | `sonos` POST `/v1/rooms/lounge/volume/down` | shows `sonos_room_lounge_volume` |
| Back | go to the home page | none |

A Mini has no seventh key, so Mute is an alternative to one of these rather than an addition (a larger deck can have
both):

| Key | Action | Feedback |
|---|---|---|
| Mute | `sonos` POST `/v1/rooms/lounge/mute/toggle` (mutes that room only, not its group) | lit while `sonos_room_lounge_muted` is `1` |

**Hue page**

| Key | Action | Feedback |
|---|---|---|
| Toggle | `hue` POST `/v1/zones/lounge/toggle` | lit while on |
| On | `hue` POST `/v1/zones/lounge/on` | none |
| Off | `hue` POST `/v1/zones/lounge/off` | none |
| Scene 1 | `hue` POST `/v1/scenes/lounge_relax/recall` | lit while active |
| Scene 2 | `hue` POST `/v1/scenes/<second scene key>/recall` | lit while active |
| Back | go to the home page | none |

Questions for the owner:

- **All-off** is on the home page (PLAN section 7). Should it need two presses to confirm?
- **The status key** has no free key on these pages. The proposal is that the two page keys on the home page double
  as the status display (the link state as text, red when `deck_sync_ts` is stale); the alternative is to give up
  a key for a separate one.
- **Brightness keys** are not proposed for the Mini. `hue` POST `/v1/zones/lounge/brightness/up` and `/down` need
  no body, so two keys could use them if the owner wants them.
- Scene 2 and any further scene need their own `hue_scene_<key>_active` variable, so it must be in
  `deck.variables.hue-scenes`.
