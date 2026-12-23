package org.gregochr.home.sonos.relay;

import java.net.InetAddress;

/**
 * One listener's connection that has ended.
 *
 * @param from the listener's address
 * @param reason how it ended
 * @param tick the ticker reading when it ended
 */
public record Ending(InetAddress from, EndReason reason, long tick) {
}
