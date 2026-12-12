package org.gregochr.home.sonos.testing;

import java.util.List;
import java.util.Set;

import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.HouseholdChoice;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.device.PlayerId;

/** The fake identifiers every fixture and test uses; the fixture scanner allows these and nothing else. */
public final class FakeIds {

    public static final String PLAYER_1 = "RINCON_00000000000101400";
    public static final String PLAYER_2 = "RINCON_00000000000201400";
    public static final String PLAYER_3 = "RINCON_00000000000301400";
    public static final String PLAYER_4 = "RINCON_00000000000401400";
    public static final String PLAYER_5 = "RINCON_00000000000501400";
    public static final String PLAYER_6 = "RINCON_00000000000601400";
    public static final String PLAYER_7 = "RINCON_00000000000701400";
    public static final String PLAYER_8 = "RINCON_00000000000801400";
    public static final String PLAYER_9 = "RINCON_00000000000901400";

    public static final List<String> PLAYERS = List.of(PLAYER_1, PLAYER_2, PLAYER_3, PLAYER_4, PLAYER_5, PLAYER_6,
        PLAYER_7, PLAYER_8, PLAYER_9);

    public static final String HOUSEHOLD_1 = "Sonos_FAKEHOUSEHOLD000000000001";
    public static final String HOUSEHOLD_2 = "Sonos_FAKEHOUSEHOLD000000000002";

    public static final Set<String> HOUSEHOLDS = Set.of(HOUSEHOLD_1, HOUSEHOLD_2);

    /**
     * A household that was discovered by SSDP, with nothing special about it.
     *
     * @return the status a fake starts with
     */
    public static HouseholdStatus household() {
        return new HouseholdStatus(Discovery.SSDP, HouseholdChoice.CHOSEN, List.of(), null, 0, false, false);
    }

    private FakeIds() {
    }

    public static PlayerId player(int number) {
        return new PlayerId(PLAYERS.get(number - 1));
    }
}
