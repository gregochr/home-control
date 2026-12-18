### Fixed — a Hue wake ramp no longer cancels itself on the bridge's in-flight reports

While a long transition runs, the bridge reports values from part-way through it, and those can lag by most of a
glide. The Hue watch judged a report by the last two aims only, so a wake ramp (a call and a minute-long glide every
minute) was cancelled as `external-change` when its third call landed. The watch now judges a report against a window
of time: each aim stays reportable for its own transition (at least 3 s) after it lands, so the window is the aims whose glides
may still be reported, the one landed just before them, the last aim and the aims in doubt. A value two
glides stale, or one set from outside, still cancels the ramp. Sonos is unchanged.
