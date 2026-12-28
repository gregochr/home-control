### Added — the services say what they do not know

A Sonos room, `household/home` and Hue's `bridge/home` have a new `reported.unknown` member: the names of the members the service does not know yet, left out when there are none. Every member not named there is the service's word, and null means empty (ADR-0045).
