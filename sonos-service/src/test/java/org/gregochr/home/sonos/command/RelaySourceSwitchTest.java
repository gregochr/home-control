package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.anHourOn;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.ends;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.givenBack;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.later;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.offline;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.online;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.room;

import java.util.List;

import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.EndReason;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Another source chosen in the Sonos app, whose report is lost: the read right before a load is what tells, and the
 * room is never loaded over it (docs/STEP-11.md 3.5).
 */
class RelaySourceSwitchTest {

    @ParameterizedTest(name = "{0}, out of reach {2}")
    @CsvSource({
        "another station, x-sonosapi-stream:other?sid=254, false",
        "an album, x-rincon-queue:RINCON_00000000000101400#0, false",
        "line-in, x-rincon-stream:RINCON_00000000000101400, false",
        "the television, x-sonos-htastream:RINCON_00000000000101400:spdif, false",
        "nothing, '', false",
        "another station, x-sonosapi-stream:other?sid=254, true",
        "an album, x-rincon-queue:RINCON_00000000000101400#0, true",
        "line-in, x-rincon-stream:RINCON_00000000000101400, true",
        "the television, x-sonos-htastream:RINCON_00000000000101400:spdif, true",
        "our station at its own address, x-sonosapi-stream:s1?sid=254, true",
        "our station at its own address, x-sonosapi-stream:s1?sid=254, false",
    })
    void theOtherSourceIsLeftAloneAndNothingIsSilenced(String source, String uri, boolean outOfReach)
            throws Exception {
        try (RelayRig relay = anHourOn()) {
            if (outOfReach) {
                offline(relay);
            }
            ends(relay, EndReason.WRITE_STUCK);
            // No report says so.
            relay.rig.sonos.loadedOf(1, uri, relay.rig.sonos.trackNow(1));
            relay.rig.sonos.transportOf(1, TransportState.PLAYING);
            if (outOfReach) {
                later(relay, 180);
                online(relay);
            }

            later(relay, 60);

            assertThat(givenBack(relay)).isEmpty();
            assertThat(room(relay).owed).isNull();
            // The report that was lost is made up for.
            assertThat(room(relay).media).isEqualTo(uri);
            assertThat(relay.counts.silent(RelayScript.player(1))).isFalse();
        }
    }

    /** Stopped there, so that only the address tells it from the room that was lost on the relay's. */
    @ParameterizedTest
    @ValueSource(strings = {"dropped", "unheard", "offline"})
    void ourStationChosenAtItsOwnAddressAndStoppedIsLeftAloneToo(String lost) throws Exception {
        try (RelayRig relay = anHourOn()) {
            if ("offline".equals(lost)) {
                offline(relay);
            }
            ends(relay, EndReason.WRITE_STUCK);
            if ("unheard".equals(lost)) {
                relay.stations.get(0).endings = List.of();
            }
            relay.rig.sonos.loadedOf(1, RelayRig.URI, relay.rig.sonos.trackNow(1));
            relay.rig.sonos.transportOf(1, TransportState.STOPPED);
            if ("offline".equals(lost)) {
                later(relay, 180);
                online(relay);
            }

            later(relay, 90);

            assertThat(givenBack(relay)).isEmpty();
            assertThat(room(relay).owed).isNull();
        }
    }
}
