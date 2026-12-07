package org.gregochr.home.sonos.device;

/**
 * What is playing, from a track's DIDL metadata. Each part is cleaned of control characters and cut to 200
 * characters, and is null when the speaker sent none.
 *
 * @param title the title
 * @param artist the artist
 * @param album the album
 */
public record Track(String title, String artist, String album) {
}
