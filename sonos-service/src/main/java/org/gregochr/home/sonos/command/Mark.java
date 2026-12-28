package org.gregochr.home.sonos.command;

/**
 * A moment, in the one order that commands, reports and loads are numbered in.
 *
 * @param seq the number in that order
 * @param at the monotonic ticker's reading, for the time limits
 */
public record Mark(long seq, long at) {
}
