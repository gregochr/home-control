### Fixed — an item the music service does not know ends unplayable

A speaker answers an unknown playlist or album with UPnP fault 804, which ended as a device error. It now fails as `conflict` with `reason: unplayable`. The docs and code comments now say what the speaker test proved and what it left untested: among other things, `next` in a paused room stays paused, and a playlist started in the Sonos app from your own library names no `item`.
