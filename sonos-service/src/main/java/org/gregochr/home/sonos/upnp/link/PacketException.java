package org.gregochr.home.sonos.upnp.link;

import java.io.Serial;

/**
 * Ends the reading of one mDNS packet with the reason it was refused. It has no message, no cause and no stack
 * trace, so nothing a packet held can reach a log through it, and refusing a flood of bad packets stays cheap.
 */
final class PacketException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final MdnsRejection reason;

    PacketException(MdnsRejection reason) {
        super(null, null, false, false);
        this.reason = reason;
    }

    MdnsRejection reason() {
        return reason;
    }
}
