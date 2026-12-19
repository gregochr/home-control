### Fixed — a Sonos ramp writes its start level at once

A Sonos volume ramp with an explicit `from` left the room at its old volume until the curve's first level crossed
(seconds into the ramp), then jumped to the curve. The ramp is now first due at its origin, so the room and every
tracked member of its group are written at the start level at once, and the curve's points follow. A ramp that starts
late, or whose start write is retried after five minutes, writes the curve's level at that moment, not `from`. A ramp
whose first point is within 500 ms of its origin keeps that point as its first call.

The watch tolerates the level every tracked room had before the ramp (a span, lowest to highest) for the first
aim's reach, 3 s after the start write lands, or until a second aim lands: a lagging report of any room's old level
just after the start write no longer rebases the ramp, and a slow ramp does not tolerate an outside change for its
whole wait. Hue is unchanged.
