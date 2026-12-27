package org.gregochr.home.sonos.upnp;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.DeviceCalls;
import org.gregochr.home.sonos.device.ItemTarget;
import org.gregochr.home.sonos.device.PlayerId;

/** The play of a music service's item, on top of the speaker's ordinary calls. */
interface ItemCalls extends DeviceCalls {

    /** The calls these are made with. */
    SonosCalls speaker();

    @Override
    default CallResult<Void> playItem(PlayerId coordinator, ItemTarget target, Deadlines addDeadlines,
                                      Deadlines deadlines) {
        return new ItemPlays(speaker(), new ItemQueueCalls(speaker()), ItemPlays.RANDOM_TRACK)
            .play(coordinator, target, addDeadlines, deadlines);
    }
}
