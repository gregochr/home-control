package org.gregochr.home.sonos.upnp;

/**
 * The tracks one {@code AddURIToQueue} put in the queue.
 *
 * @param first the number of the first, from 1
 * @param count how many, at least 1
 */
record AddedTracks(int first, int count) {
}
