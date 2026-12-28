### Added — the services say what they do not know

A Sonos room, `household/home`, a Hue room or zone, `bridge/home` and a music entry have a new `reported.unknown` member: the names of the members the service does not know (not read yet, or it cannot tell which), left out when there are none. Every member not named there is the service's word, and null means empty (ADR-0045).
