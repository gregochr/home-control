package org.gregochr.home.sonos.upnp.link;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** What is logged when a speaker refuses a SUBSCRIBE and when it accepts one again (never an address or a SID). */
final class Refusals {

    private static final Logger LOG = LoggerFactory.getLogger(Refusals.class);

    private Refusals() {
    }

    /** The first refusal of a key, to run once the book's lock is released. */
    static Runnable refused(LinkKey key, String cause) {
        return () -> LOG.warn("A speaker did not accept a subscription, so its events are silent; it is retried "
            + "with a growing wait player={} service={} result={}", key.player().hashed(), key.service(), cause);
    }

    /** The grant that follows refusals, to run once the book's lock is released. */
    static Runnable recovered(LinkKey key) {
        return () -> LOG.info("A speaker accepted a subscription it had refused or not answered player={} "
            + "service={}", key.player().hashed(), key.service());
    }
}
