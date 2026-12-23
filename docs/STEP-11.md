# Step 11: radio that survives cut connections (the relay)

Owner request, 2026-12-22: find out why the radio pauses, fix it, and make it automatic: "if I add Classic FM Movies then
magic just needs to happen". The decision is recorded in [ADR-0037](adr/0037-radio-relay-in-sonos-service.md).
**Reviewed through two lenses (2026-12-22); the findings are folded in (section 10).**

## 1. What was measured (2026-12-21 and 22)

- Long-lived connections from the house are silently cut several times a day, at the router or on the provider's line.
  The connection stays open and no more data comes. New connections work at once. Unrelated stations are cut in the same
  half second.
- A speaker notices only when its buffer runs dry, about 19 s later, and is then silent for about 2 s while it reconnects.
  Once it stopped altogether.
- A prototype relay, outside this repo, hid 7 of 7 real cuts. The speaker kept one connection to it for over 5 hours.
- **The station replays its last 14 to 15 s to every new connection, byte for byte the same** (Classic FM and Classic FM
  Calm). So a new connection can be joined to the old one with nothing lost or repeated.
- **While a radio favourite plays, the speaker reports the station's real address** as its current track URI, such as
  `aac://https://host/path`, though the favourite itself is an opaque `x-sonosapi-stream:` id. `PlayerReport` already
  carries it (`currentTrackUri`).
- Song titles come in the stream as ICY metadata, only when asked for (`Icy-MetaData: 1`, then `icy-metaint: 8000`), as
  `StreamTitle='Artist - Title'`. It is empty during speech and adverts.

## 2. What it covers

Nobody lists stations. A source is relayed when it proves suitable, and otherwise plays exactly as today.

| Source | Relayed? |
|---|---|
| A radio favourite whose real address is one continuous MP3 or AAC stream (Global Player stations, most internet radio) | Yes, by itself, including favourites added later |
| `POST …/stream` | No. The service never fetches a caller's URL (`docs/API.md`), and liminal's streams never cross the router |
| Radio sent as many short files (HLS; perhaps BBC Sounds, probe P3) | No. A cut costs one short file, which the speaker can ask for again. 11b logs rebuffers, so we will know if it matters |
| Spotify, Apple Music and other on-demand tracks | No. Only the speaker may fetch them. It downloads ahead and can resume a file |

## 3. How it behaves

### 3.1 One internal command: reload
Everything that moves a playing room between the station and the relay is one new command, `reload`, to the relay or to the
station directly. It is queued on the coordinator's queue like any command and holds the usual locks.
- **Guard, checked under the coordinator lock right before sending:** a direct read says the coordinator, the favourite and
  `PLAYING` are as they were, and the coordinator's command count is unchanged. That count is new: every transport, play,
  ramp and grouping command on any room of the group raises it when accepted. If the guard fails, nothing is sent.
- **Ramps:** a reload to the relay is not started while a ramp covers a room of the group; it is tried again when the ramp
  ends. A reload to the station never cancels a ramp: the ramp watch treats the two addresses as one media and ignores the
  `STOPPED` that the reload itself causes.
- It appears in `GET /v1/commands` and as a `command` event with client id `sonos-service`.
- At most 3 reloads per room in 15 minutes. After that the room stays on the station directly for an hour.

### 3.2 Learning a station
1. A favourite plays directly, as today, when its address is not known.
2. When the room reports `PLAYING`, the service reads the coordinator's media URI and track URI **in one direct read**.
   (Merging events could pair a new favourite with the previous one's address.) If the media URI is the favourite's and the
   track URI wraps an `http` or `https` URL, that URL is the candidate.
3. The relay opens it. It is suitable when it answers 200 (`ICY 200 OK` counts), its type is `audio/mpeg`, `audio/aac` or
   `audio/aacp`, it has no `Content-Length`, its audio parses as MP3 or ADTS frames, and after the opening burst it arrives
   at about real-time speed. A file sent without a length fails that last test.
4. The room is reloaded to the relay: one gap of about 1 to 2 s. The verdict takes about 11 s of one connection (a 3 s
   burst, then 8 s measured), so the first automatic reload comes roughly 11 to 15 s into the first play.

The address is kept in memory by favourite id, with the favourite's own URI; when that URI changes it is learned again. After
a restart each station is learned again on its first play. An unsuitable station is not tried again for 24 hours.

A favourite started in the Sonos app is learned from but not reloaded (section 9).

### 3.3 Playing a known station
The favourites are browsed on every play, as today, so a removed favourite still fails with `unknown-resource`. Before the
play takes any lock, the relay opens the station. **Only if valid audio arrives within 2 s is the speaker given the relay
address.** Otherwise the favourite plays directly, so an old address can never cause silence.

### 3.4 Relaying
- One upstream connection per station, however many rooms listen. It is open only while someone listens, plus 60 s.
- A ring buffer of the last 60 s, at most 4 MB per station, at most 4 stations. A fifth plays directly.
- **A cut** is no data for `max(2.5 s, 3 × the longest normal gap seen)`, capped at 8 s, or a closed connection. The relay
  reconnects at once, then after 0.5, 1, 2 and 4 s.
- **Joining:** the last 8 KB in the ring is looked for in the new connection's replay. If it matches in more than one place
  (digital silence), the compared tail is extended backwards until the match is unique.
- **No match** (an advert break served differently, or an outage longer than the replay): continue at the first whole frame
  nearest the expected position by elapsed time. This may be a small audible skip, never a stop.
- A new listener starts about 15 s behind the newest audio, on a whole frame, so the speaker fills its buffer at once.
- ICY metadata is taken out before audio reaches the ring (it would break the join) and kept with its audio position. It is
  put back per listener at that listener's own interval, so the speaker shows the song. Only `StreamTitle` is passed on,
  cleaned and cut to 200 characters.

### 3.5 Never worse than today
Each of these ends with a guarded reload to the station, which also fetches a fresh address:
- **No good audio for 10 s**, whatever the reason: refused, any error status, DNS, a changed type. The speaker still has
  buffer left. The station is then left alone for 5 minutes, doubling to 24 hours.
- **3 failed joins in 10 minutes:** the station is judged unsuitable.
- **The speaker never reached the relay:** checked 5 s after a play or reload, with no lock held, for a connection from that
  coordinator's own address. After 3 such misses with no speaker ever having connected (a missing firewall rule), the relay
  is `unreachable`: one warning is logged, and it is tried again after an hour.
- **Shutdown:** before the queues stop, and within the 20 s grace period, every room playing the relay is reloaded to the
  station.
- **Start-up after a crash:** once favourites are loaded, any room holding a relay address, in any transport state, is given
  the favourite instead. It plays only if the first report said `PLAYING` and no command for the room has been
  accepted since start-up; a room found `STOPPED` stays stopped but works when play is next pressed.
- The two above also run with `sonos.relay.enabled: false`. **Rolling back to a release without the relay** therefore needs
  nothing by hand after a clean stop.
- The relay port cannot be bound: the service starts anyway, with the relay `off`.
- **A reload that fails** is not tried again for 5 s. A room left over from an earlier run is given 5 tries; after that it
  is left as it is, and nothing else reloads it, until it is loaded with something else.

### 3.6 State
- **The relay URI** is `x-rincon-mp3radio://<advertised ip>:8791/radio/<favourite id>`, for AAC as well as MP3 (the
  prototype has played AAC this way all along). So `source` stays `radio`.
- State maps it back to the favourite's own URI before working out `favourite` and the media key, so deck buttons light as
  before.
- The metadata sent with it carries the favourite's title and art. `DidlWriter` cannot write art today; that is new.
- The song shows as `track`, through the existing radio parsing.
- No relay or station address appears in state, events or logs.
- `household/home` gains optional `reported.relay`: `on`, `off` or `unreachable`.

### 3.7 Rooms that stop by themselves
Not resumed yet. The known cause is a cut, and those are now hidden. The relay holds the speaker's connection, so it can
often tell a drop from someone pressing stop, but not always (a speaker that is switched off looks the same), and a wrong
guess restarts music someone stopped. 11b logs, for each stop of a relayed room, how the connection ended. If rooms still
stop by themselves, that log decides how to build the resume.

## 4. Security
- The address comes from a speaker, so ADR-0032's address rules apply: public addresses only, every resolved address
  checked, never on-link or our own, and the connection pinned to the checked one. IP-literal hosts are refused.
- Plain `http` is allowed, because the speaker would have used it. Ports 80, 443 and 1024 to 65535.
- At most one redirect, checked again from scratch, and never from `https` to `http`.
- The address may carry a token, so it is a secret: never logged, never in a `toString`, state or problem.
- The relay port answers only `GET` and `HEAD` for `/radio/<favourite id>`, only for learned stations, and only to known
  speakers' addresses. At most 32 connections; a request head of at most 8 KB within 5 s.
- Not JDK `HttpServer`: it sends an endless body chunked and has no write timeout. A small socket server on virtual threads
  sends `Connection: close` with no length, and closes a listener whose write is stuck for 30 s.

## 5. Where the code goes
A new Spring-free package `relay` in `sonos-service`, which knows nothing of rooms, UPnP or favourites:

| Class | Job |
|---|---|
| `Station` | the ring, positions, listeners, and the only thread that owns the upstream |
| `Upstream` (port) | opens an address, gives the answer's head, its raw bytes and its metadata interval |
| `JoinFinder`, `FrameScanner`, `IcyReader`, `IcyWriter` | pure functions |
| `RelayServer` | the socket server |

- **The `relay` package strips ICY**, not the client: the client returns the raw bytes and the interval. The client
  speaks HTTP/1.0 and refuses a chunked or otherwise coded answer.
- **The upstream client is new**, in `upnp`: the art client is TLS-only, buffers whole images and runs under one deadline.
  Only `OutsideLookups`, `PublicAddresses`, `LocalAddresses` and `OutsideHost` are shared. It gets its own lookup pool, so
  art can never delay a reconnect.
- `RelayDirectory` (in `room`) maps a favourite id to its address and verdict. `ReloadSpec` and its runner are in `command`.
- Config, both optional: `sonos.relay.enabled` (default true), `sonos.relay.port` (default 8791).
- **Also changes:** `SonosLayersArchitectureTest` (the new layer), ADR-0014 and ADR-0032 (notes), `AGENTS.md`, PLAN 3.5, 4
  and 5.5, `openapi.json` and `docs/API.md` (`reported.relay`, the `reload` command, ramps), SETUP section 5 (firewall),
  `config.example.yaml`.

## 6. Probes, run as hardware checks after 11b is deployed
They are not run before 11b: neither 11a nor 11b waits for them. After 11b is deployed, on the office pair, by the planning
session. They are audible, so the owner is asked first.

| | Question |
|---|---|
| P1 | Does the speaker show the title, art and ICY song when they come from the relay? |
| P2 | How long is the reload gap, and how long does the speaker play on after the relay dies? |
| P3 | What address do BBC Sounds and talkSPORT favourites reveal? |
| P4 | Does a group of two rooms still make one connection? |

## 7. Pull requests
| PR | Contents |
|---|---|
| 11a | The `relay` package and the upstream client, with their tests. Nothing uses them yet |
| 11b | Learning, `reload`, playing through the relay, state, fallbacks, shutdown and start-up, config and docs, and log lines for rebuffers and for how a relayed room's connection ended. Also: turn the relay off with one warning when certificate fetching is on (ADR-0032), and set `networkaddress.cache.negative.ttl` to 1 at start-up, with a test, because the JDK's 10 s cache of a failed lookup would outlast the 10 s fallback |

Both are foundational: two review lenses each before the PR opens. The prototype is stopped just before 11b is deployed,
since it uses the same port.

**Separate fix, not part of this step:** `/stream` refuses an `https` URL with 409 `unplayable`, though `docs/API.md`
promises it works (seen 2026-12-22). Find the form the speaker accepts, or correct the document.

## 8. Tests that matter
- **Join:** the output across a cut equals the uncut stream byte for byte, for cuts at every offset of a frame, in AAC and
  MP3, with ICY on and off, and with silent frames either side (longer than the tail, too).
- No match continues on a whole frame. A tail that spans the ring's edge still matches.
- A new connection that goes silent at once (seen at 22:03 on 2026-12-22); a listener joining in the middle of a cut; the
  last listener leaving as another joins (one upstream thread, always).
- **Guard:** a pause, a play, a regroup or a ramp from any room of the group between learning and the reload means nothing
  is sent.
- **Ramps:** one running through a reload to the station still finishes.
- Every case in 3.5 ends with the favourite playing directly, and no lock is held during any wait.
- A favourite started straight after another never learns the other's address.
- No address reaches a log, state or problem, with a tokenised address.
- Fake clock and scripted upstreams, no sleeps.

## 9. Owner decisions (2026-12-22)
1. A station started **in the Sonos app** is not moved to the relay for now: the app would show it as a plain stream instead
   of the favourite. It is still learned from.
2. This step comes before liminal (9g).
3. Rooms that stop by themselves are not resumed yet (3.7).

## 10. What the review changed
- One guarded `reload` command replaces four separate ways of switching. The first draft had no way to know that nothing had
  been commanded since, and its switches cancelled ramps.
- Waits moved outside the locks. The first draft would have blocked volume and pause presses for 5 s.
- The relay address is used only once audio is flowing, and a clean stop hands every room back first.
- Learning uses one direct read, and state maps the relay address back to the favourite.
- Cut: relaying `/stream` URLs. Deferred: resuming stopped rooms.
