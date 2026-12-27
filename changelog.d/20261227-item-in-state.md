### Added — a Sonos room's state names the music item it is loaded with

`rooms/{room}` has a new `item` field, `{provider, type, id}` or null, set whichever app loaded the Apple Music playlist, album or track. It is null after a restart until the speaker's first event, so it is not proof that a play worked.
