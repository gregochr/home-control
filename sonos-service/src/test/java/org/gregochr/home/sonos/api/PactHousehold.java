package org.gregochr.home.sonos.api;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.Track;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.FakeIds;

/** The household and the speaker reports the Sonos pact's provider states are made of. */
final class PactHousehold {

    private static final AtomicLong READ_SEQ = new AtomicLong(1_000_000);

    private PactHousehold() {
    }

    /**
     * The named rooms on fake players 1, 2, and so on.
     *
     * @param grouped whether all rooms are one group, the first coordinating, or each is alone
     * @param names the room names, in player order
     * @return a topology newer than any this class has made before
     */
    static Topology of(boolean grouped, String... names) {
        List<Player> players = new ArrayList<>();
        List<PlayerId> ids = new ArrayList<>();
        for (int index = 0; index < names.length; index++) {
            PlayerId id = FakeIds.player(index + 1);
            ids.add(id);
            players.add(new Player(id, names[index],
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 1400), 1));
        }
        List<Group> groups = new ArrayList<>();
        if (grouped) {
            groups.add(new Group(ids.get(0), ids));
        } else {
            ids.forEach(id -> groups.add(new Group(id, List.of(id))));
        }
        return new Topology(players, groups, List.of(), List.of(), READ_SEQ.incrementAndGet());
    }

    /**
     * What a speaker that plays a radio track reports.
     *
     * @return the report
     */
    static PlayerReport playing() {
        return new PlayerReport(TransportState.PLAYING, "x-sonosapi-stream:1", SourceKind.RADIO, null, null, null,
            new TrackState.Present(new Track("Track A", "Artist A", "Album A")), 20, false, false);
    }

    /**
     * A speaker that no longer answers.
     *
     * @param step the call that finds out
     * @return the failure
     */
    static CallResult.Failure<?> silent(Step step) {
        return new CallResult.Unreachable<>(Reason.CONNECT_REFUSED, step);
    }
}
