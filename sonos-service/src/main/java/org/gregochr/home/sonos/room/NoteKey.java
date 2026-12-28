package org.gregochr.home.sonos.room;

/**
 * What a note about a station is kept under: a station's own identity, or a favourite's version. It is no relay
 * address's name, and cannot be passed as one.
 *
 * @param station the station's number, or the favourite's hashed id
 * @param version the favourite's version, or empty for a station with an identity of its own
 */
public record NoteKey(String station, String version) {
}
