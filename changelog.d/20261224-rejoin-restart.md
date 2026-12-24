### Fixed — Radio stopped by a stereo pair re-forming (step 11c)

Radio that stops because a stereo pair re-forms around the speaker that was playing alone is started again on the pair,
by the service's own `reload`. It does so only while nobody has commanded the room, no ramp has covered it and it was
not muted. The volume is never raised, it gives up 60 s after the stop, and it does this at most 3 times an hour for a
room.
