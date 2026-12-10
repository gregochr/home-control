package org.gregochr.home.sonos.upnp.link;

import java.util.HashSet;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What the subscriptions log about silence: a key whose SUBSCRIBE a speaker refused or did not answer (one WARN until
 * it is granted, then one INFO), a granted key that then hears nothing (a WARN with the usual cause), and the first
 * event that ends that (an INFO). Nothing it logs names an address, a SID, a token or a callback URL.
 *
 * <p>The set of refused keys is guarded by the lock of the {@link SubscriptionBook} the manager works under: the
 * methods that touch it are called with that lock held, and the lines they hand back are run once it is released.
 */
final class SilenceLog {

    private static final Logger LOG = LoggerFactory.getLogger(SilenceLog.class);

    private final Set<LinkKey> refused = new HashSet<>();

    /**
     * Notes that a SUBSCRIBE was refused or went unanswered and will be retried.
     *
     * @param key the player and service
     * @return true if this is the first refusal since the key was last granted, so it is worth a line
     */
    boolean refuse(LinkKey key) {
        return refused.add(key);
    }

    /**
     * Notes that a SUBSCRIBE was granted.
     *
     * @param key the player and service
     * @return true if the key had been refused, so the grant is worth a line
     */
    boolean grant(LinkKey key) {
        return refused.remove(key);
    }

    /**
     * Forgets a key that was dropped.
     *
     * @param key the player and service
     */
    void forget(LinkKey key) {
        refused.remove(key);
    }

    /** Forgets every key, as the book is closed. */
    void clear() {
        refused.clear();
    }

    /**
     * The line for a first refusal.
     *
     * @param key the player and service
     * @param result what the speaker's answer was
     * @return the WARN, to run outside the lock
     */
    Runnable refusedLine(LinkKey key, GenaResult result) {
        GenaResult.Kind kind = result.kind();
        return () -> LOG.warn("A speaker did not accept a subscription, so its events are silent; it is retried "
            + "with a growing wait player={} service={} result={}", key.player().hashed(), key.service(), kind);
    }

    /**
     * The line for a grant that follows refusals.
     *
     * @param key the player and service
     * @return the INFO, to run outside the lock
     */
    Runnable grantedLine(LinkKey key) {
        return () -> LOG.info("A speaker accepted a subscription it had refused or not answered player={} "
            + "service={}", key.player().hashed(), key.service());
    }

    /**
     * A granted subscription has heard nothing in time.
     *
     * @param key the player and service
     */
    void unheard(LinkKey key) {
        LOG.warn("A subscription has delivered no event yet, so its events are silent; check the firewall "
            + "(docs/SETUP.md) player={} service={}", key.player().hashed(), key.service());
    }

    /**
     * The first event of a silent subscription arrived.
     *
     * @param key the player and service
     */
    void heard(LinkKey key) {
        LOG.info("A silent subscription delivered an event; its events are no longer silent player={} service={}",
            key.player().hashed(), key.service());
    }
}
