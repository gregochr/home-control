package org.gregochr.home.sonos.fixtures;

import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.ItemTarget;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;

/**
 * Breaks the coordinator rule, to show that the rule covers an item's play. It is a test source, so the service's own
 * architecture checks, which leave tests out, never see it.
 */
public final class PlaysAnItemWithoutTheHold {

    private PlaysAnItemWithoutTheHold() {
    }

    static void play(SonosTransport transport, PlayerId player, ItemTarget item, Deadlines deadlines) {
        transport.playItem(player, item, deadlines, deadlines);
    }
}
