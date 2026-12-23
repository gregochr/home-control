### Added — The radio relay engine (step 11a, not used yet)

A new `relay` package in sonos-service keeps the last minute of a station's audio, notices a cut connection within a
few seconds, connects again and joins the new connection to the old one byte for byte, and can serve the result to
speakers from its own small socket server. A new upstream client opens stations under the outside address rules
(ADR-0037, `docs/STEP-11.md`). Nothing in the running service uses either yet.
