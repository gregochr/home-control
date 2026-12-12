package org.gregochr.home.sonos.room;

/**
 * The {@code mute} family's value: whether a room is muted, or is about to be.
 *
 * @param muted true if the room's own player is muted
 */
public record MuteValue(boolean muted) {
}
