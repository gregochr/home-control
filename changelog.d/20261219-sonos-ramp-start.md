### Fixed — a Sonos ramp writes its start level at once

A Sonos volume ramp with an explicit `from` left the room at its old volume until the curve's first level crossed
(seconds into the ramp), then jumped to the curve. The ramp is now first due at its origin, so the room and every
tracked member of its group are written at the start level at once, and the curve's points follow. A ramp whose first
point is within 500 ms of its origin keeps that point as its first call. The watch tolerates the level every tracked room had
before the ramp (a span, lowest to highest), so a lagging report of any room's old level after the start write no
longer rebases the ramp. Hue is unchanged.
