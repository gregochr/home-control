### Fixed — a room is not left silent after a move to the relay or a failed reload

A speaker that connects to the relay and then plays nothing is now given its station's own address and played. A volume
ramp or a grouping change that lands while a failed reload is being put right no longer costs the room its music: it is
started again afterwards. A pause or a new play still wins. A room is started by itself only for a short time: within
30 seconds of a new load, and within 10 minutes of a failed one.
