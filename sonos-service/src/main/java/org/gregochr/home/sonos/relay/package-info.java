/**
 * The radio relay engine (docs/STEP-11.md, ADR-0037): one upstream connection per station, a ring of its last
 * seconds of audio, joining a new connection to a cut one, and a small socket server that sends the ring to
 * speakers. It knows nothing of rooms, UPnP, favourites or Spring; the upstream is reached through
 * {@link org.gregochr.home.sonos.relay.Upstream}.
 */
package org.gregochr.home.sonos.relay;
