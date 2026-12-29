package org.gregochr.home.sonos.command;

/**
 * A thing learned of a room, as it is told: when it happened, by the one order of {@link Mark}, and the number its
 * source gave it, by which a second telling is known.
 *
 * @param at when it happened
 * @param number the event's own number: a press's, a load's, a read's, a notify's, or the mark's where it has none
 * @param room the room
 * @param what what was learned
 */
record Told(Mark at, long number, String room, RoomEvent what) {
}
