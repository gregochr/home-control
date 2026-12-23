package org.gregochr.home.sonos.testing;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.room.SonosSettings;

/** Settings for tests: the defaults the service ships with, and a few the tests change. */
public final class TestSettings {

    private TestSettings() {
    }

    /** The defaults: a step of 3 and a cap of 60 everywhere. */
    public static SonosSettings defaults() {
        return of(3, 60, Map.of(), "", Map.of(), Map.of());
    }

    /** The defaults with other volume rules. */
    public static SonosSettings volumes(int step, int maxVolume, Map<String, Integer> caps) {
        return of(step, maxVolume, caps, "", Map.of(), Map.of());
    }

    /** The defaults with pins. */
    public static SonosSettings pinned(Map<String, String> roomPins, Map<String, String> favouritePins) {
        return of(3, 60, Map.of(), "", roomPins, favouritePins);
    }

    /** Settings with every rule given. */
    public static SonosSettings of(int step, int maxVolume, Map<String, Integer> caps, String defaultCoordinator,
                                   Map<String, String> roomPins, Map<String, String> favouritePins) {
        return SonosSettings.parse(raw(step, maxVolume, caps, defaultCoordinator, roomPins, favouritePins));
    }

    /** The values before any rule is checked. */
    public static SonosSettings.Raw raw(int step, int maxVolume, Map<String, Integer> caps, String defaultCoordinator,
                                        Map<String, String> roomPins, Map<String, String> favouritePins) {
        return new SonosSettings.Raw(8781, 3400, 1905, "", List.of(), "", step, maxVolume, caps, defaultCoordinator,
            Duration.ofMinutes(10), roomPins, favouritePins, true, "224.0.0.251",
            new SonosSettings.Raw.Art("any", List.of()));
    }

    /** The defaults, with the relay as given. */
    public static SonosSettings relay(boolean enabled, int port) {
        SonosSettings base = defaults();
        return new SonosSettings(base.serverPort(), base.eventPort(), base.ssdpPort(), base.advertiseIp(),
            base.seedIps(), base.household(), base.volumeStep(), base.maxVolume(), base.maxVolumePerRoom(),
            base.defaultCoordinator(), base.favouritesRefresh(), base.pins(), base.mdns(), base.mdnsGroup(),
            base.artRules(), enabled, port);
    }
}
