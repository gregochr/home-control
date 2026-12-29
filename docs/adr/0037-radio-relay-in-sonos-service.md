# ADR-0037: sonos-service relays radio to hide cut connections

## Status

Accepted, 2026-12-22, by the owner (`docs/STEP-11.md`, section 9). Built in steps 11a and 11b (2026-12-23); the
hardware checks in STEP-11 section 6 follow its deploy.

## Context

Long-lived connections from the house are silently cut several times a day, outside this project's control. A speaker
notices about 19 s later and goes silent for about 2 s, and sometimes stops. Speakers offer no setting for it. Stations
replay about 14 s of identical audio to each new connection, so something that notices sooner can join the two without a
gap. A prototype hid 7 of 7 real cuts. The owner wants it to apply by itself to any station added later.

## Decision

- sonos-service pulls a station's stream itself and serves it to the speakers from its own port, joining a new connection
  to the old one inside the speaker's buffer.
- It learns a station's address from what the speaker reports while playing it. No station is configured.
- The address a speaker is given names the favourite and which version of it (a hash of its URI), so a room keeps what it
  was given when the favourite is edited and another room is moved with the new one.
- Anything that is not one continuous MP3 or AAC stream, or cannot be relayed for any reason, plays directly as before.
- This makes the service a fetcher of outside audio, under ADR-0032's address rules, for addresses
  learned from a speaker only, never for a URL a caller sends.

**Amended 2026-12-27** (step 12.3a). A Global Player station is kept by its own identity, service 279 and its number
(`global_svc_<n>`, read strictly; the account's `sn` and the `flags` differ between what is browsed, sent and reported),
not by the favourite. Favourites of one station, under different accounts too, therefore share one learned stream
address, one station being pulled, one verdict and one spell of silence. That sharing, and what follows from it for an
edited favourite (below), are the changes in behaviour. An address that stops working is dropped as before. The address a speaker is given still names the favourite and its version, and
the room is still given that favourite back, so a favourite's play makes the same calls as before. A favourite edited
from one number to another keeps its id: a room on the old name stays on the old station, and the old name goes on
being served by the station its number names, where before only the version now listed was. A change of `sn` or `flags`
alone learns nothing again and keeps the verdict and the quiet count. A favourite edited from another service to Global
Player stops serving its old address once the new one is learned. A name a room is on, was offered or was given is never
forgotten by the bound on versions kept. Stations of other services are kept by the favourite, as before.

**Amended 2026-12-28** (step 12.3a). A Global Player station is also played by its number alone, as the item
`global-player` / `station` / `global_svc_<n>`, with no favourite. Its relay name is `/radio/global_svc_<n>`, with no
version: the number says all there is to say, so a room found on that name after a restart is given its station back
with nothing kept. A request for it serves only a station already learned, and starts nothing. It is counted and
guarded as a favourite's play is, and a failed play through the relay is made directly once. It borrows the title and
picture of a favourite of the station if the household has one, and state names no favourite for it.

The rule for sharing: what is learned about a station is every room's (address, verdict, quiet spells, the one upstream
connection); what happens to a room is that room's alone (a failed play, a failed read, a stop, a missed move), and may
never remove, block or delay what another room depends on. So whether a room is moved to the relay is decided at each
tick from what is true then, not at the moment of the verdict. Deciding that way needs brakes: a move that may have
stopped the music counts towards the reload limit whether it worked or not; a room is not moved again to a station it came
off until it is played again or the station is learned again; nothing is moved until 10 s after the last command for its
group; and, whatever the cause, one play is moved at most twice, however long it lasts. A play
that gets no audio marks a station stale and never forgets it, so no room's failure can leave another's address unserved.
Nor is a room left silent by us forgotten for a command that says nothing of what to play: a ramp or a grouping command
ends no debt and stops no recovery under way (only a move to the relay gives way to it). A speaker that connects and plays nothing is given its
station. Starting a room by itself is bounded (owner decisions, 28 Dec 2026). One record of intents per room decides
it: silence or music, written when the command arrives, whatever then becomes of it, and by the report for a stop or a
start made in the Sonos app; the last one decides. A stop in the app may be undone only within 30 s of a play whose music
has not been seen playing, and once per play; music owed after our own failed move is owed for 10 minutes; a speaker the
service could not reach, back stopped, gets it within them even if someone stopped it unseen ("Gets music back"). A
speaker that gives up by itself cannot be told from a person's stop and stays silent (STEP-11 3.5). Whether a recovery may load a room is decided in one place, by the reload under the coordinator's lock, because a
check made when it was queued is stale by the time it runs; a command accepted and not yet run makes it wait without
holding anything.

## Options considered

- **A list of stations in config.** Simplest, but every new favourite would need a config change. The owner refused it.
- **A separate relay service.** It would outlive a sonos-service restart, but a release restarts every app anyway
  (ADR-0023), services do not call each other, and sonos-service would still have to know the relay address to keep the
  favourite's name, fall back and resume.
- **Only restart a room that stopped.** Does not hide the pause.
- **Fix the network only.** Worth doing too, but it is the provider's equipment and may come back.
- **The relay inside sonos-service** (chosen).

## Consequences

- Cuts are inaudible for the stations it covers, and song titles still show.
- Radio now depends on this service while it plays. A clean stop hands rooms back to the station first, with a short gap;
  a crash can leave a room stopped.
- Accepted risk: a station may use plain `http`, so the TLS name check that ADR-0032 relies on for a name resolving to
  the home's own public address does not apply. A device posing as a speaker could make the service send one blind `GET`
  there. Accepted because such a device is already on the LAN and can send the same request itself, and nothing is
  returned unless it is audio.
- One more port is open to the speakers, and it needs a firewall rule. Without the rule, radio plays directly.
- The Sonos app shows a relayed station as a plain stream with its name, not as the favourite.
