package org.gregochr.home.sonos.command;

import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;

/** The numbers of the rig's players. */
final class FakeNumbers {

    private FakeNumbers() {
    }

    static int of(Player player) {
        return player.id().equals(FakeIds.player(1)) ? 1 : 2;
    }

    static PlayerId partner() {
        return FakeIds.player(9);
    }
}
