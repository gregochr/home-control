### Added — the deck knows which music item a room is loaded with

deck-adapter writes a new variable for each Sonos room, `sonos_room_<room>_item`, holding `apple-music:<type>:<id>` or empty, so a button for one album, playlist or song can light up. Create the new variables from the adapter's `GET /v1/variables` straight after the release: the nightly backup fails while one is missing, and a Companion import replaces every variable, so export first. With eight variables a room, a deck can have at most 31 Sonos rooms (it was 35).
