package org.gregochr.home.sonos.testing;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.upnp.link.SonosLink;

/**
 * Waits for a link's discovery to be between attempts. A round outlives the close of the link that started it (it
 * ends at its own window), so a test that starts a link and closes it at once would leave a round to log into the
 * next test. The link counts an attempt from the moment it is handed to its executor until both rounds, the
 * confirming and the notice of the change are done, so this cannot pass before the attempt has started, or between
 * the SSDP round and the mDNS one.
 */
public final class DiscoveryIdle {

    private DiscoveryIdle() {
    }

    /**
     * Returns once the link has no discovery attempt queued or running.
     *
     * @param link the link, which may already be closed
     */
    public static void await(SonosLink link) {
        Eventually.await("the link's discovery attempts to end", link::discoveryIdle);
    }
}
