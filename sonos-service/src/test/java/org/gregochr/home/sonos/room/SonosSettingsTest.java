package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.gregochr.home.platform.core.ResourceKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Every rule that stops start-up, and the values that are accepted. */
class SonosSettingsTest {

    private static final String PIN_ID = "0123456789abcdef";

    /** The default values, changed one field at a time by name. */
    private static final class Fields {

        private int port = 8781;
        private int event = 3400;
        private int ssdp = 1905;
        private String advertise = "";
        private List<String> seeds = List.of();
        private String household = "";
        private int step = 3;
        private int max = 60;
        private Map<String, Integer> caps = Map.of();
        private String coordinator = "";
        private Duration refresh = Duration.ofMinutes(10);
        private Map<String, String> roomPins = Map.of();
        private Map<String, String> favouritePins = Map.of();

        private Fields port(int value) {
            this.port = value;
            return this;
        }

        private Fields event(int value) {
            this.event = value;
            return this;
        }

        private Fields ssdp(int value) {
            this.ssdp = value;
            return this;
        }

        private Fields advertise(String value) {
            this.advertise = value;
            return this;
        }

        private Fields seeds(List<String> value) {
            this.seeds = value;
            return this;
        }

        private Fields household(String value) {
            this.household = value;
            return this;
        }

        private Fields step(int value) {
            this.step = value;
            return this;
        }

        private Fields max(int value) {
            this.max = value;
            return this;
        }

        private Fields caps(Map<String, Integer> value) {
            this.caps = value;
            return this;
        }

        private Fields coordinator(String value) {
            this.coordinator = value;
            return this;
        }

        private Fields refresh(Duration value) {
            this.refresh = value;
            return this;
        }

        private Fields roomPins(Map<String, String> value) {
            this.roomPins = value;
            return this;
        }

        private Fields favouritePins(Map<String, String> value) {
            this.favouritePins = value;
            return this;
        }

        private SonosSettings.Raw build() {
            return new SonosSettings.Raw(port, event, ssdp, advertise, seeds, household, step, max, caps, coordinator,
                refresh, roomPins, favouritePins, true, "224.0.0.251", new SonosSettings.Raw.Art("any", List.of()));
        }
    }

    private static SonosSettings.Raw raw() {
        return raw(fields -> { });
    }

    private static SonosSettings.Raw raw(Consumer<Fields> change) {
        Fields fields = new Fields();
        change.accept(fields);
        return fields.build();
    }

    @Test
    void theDefaultsAreAccepted() {
        SonosSettings settings = SonosSettings.parse(raw());

        assertThat(settings.serverPort()).isEqualTo(8781);
        assertThat(settings.advertiseIp()).isEmpty();
        assertThat(settings.seedIps()).isEmpty();
        assertThat(settings.defaultCoordinator()).isNull();
        assertThat(settings.capOf("anything")).isEqualTo(60);
        assertThat(settings.pins()).isEqualTo(new Pins(Map.of(), Map.of()));
    }

    @Test
    void everyValueIsAcceptedWhenItIsRight() throws Exception {
        SonosSettings settings = SonosSettings.parse(raw(b -> b
            .port(1)
            .event(65535)
            .advertise(" 192.0.2.20 ")
            .seeds(List.of("192.0.2.21", "198.51.100.5"))
            .household(PIN_ID)
            .step(20)
            .max(100)
            .caps(Map.of("kitchen", 35))
            .coordinator(" lounge ")
            .refresh(Duration.ofDays(1))
            .roomPins(Map.of("lounge", PIN_ID))
            .favouritePins(Map.of("jazz", "fedcba9876543210"))));

        assertThat(settings.advertiseIp()).contains(InetAddress.getByName("192.0.2.20"));
        assertThat(settings.seedIps()).hasSize(2);
        assertThat(settings.household()).isEqualTo(PIN_ID);
        assertThat(settings.capOf("kitchen")).isEqualTo(35);
        assertThat(settings.capOf("lounge")).isEqualTo(100);
        assertThat(settings.defaultCoordinator()).isEqualTo(ResourceKey.of("lounge"));
        assertThat(settings.pins().rooms()).containsEntry("lounge", PIN_ID);
        assertThat(settings.pins().favourites()).containsEntry("jazz", "fedcba9876543210");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 65536})
    void aPortOutsideTheRangeIsRefusedNamingTheProperty(int port) {
        assertThatThrownBy(() -> SonosSettings.parse(raw(b -> b.port(port)))).hasMessageContaining("sonos.server-port");
        assertThatThrownBy(() -> SonosSettings.parse(raw(b -> b.event(port)))).hasMessageContaining("sonos.event-port");
        assertThatThrownBy(() -> SonosSettings.parse(raw(b -> b.ssdp(port)))).hasMessageContaining("sonos.ssdp-port");
    }

    @ParameterizedTest
    @ValueSource(strings = {"speaker.local", "::1", "192.168.1", "192.0.2.300", "1.2.3.4.5", "192.0.2.1 x"})
    void anAdvertiseAddressThatIsNotAnIpv4LiteralIsRefused(String text) {
        assertThatThrownBy(() -> SonosSettings.parse(raw(b -> b
            .advertise(text))))
            .hasMessageContaining("sonos.advertise-ip");
    }

    @Test
    void aSeedThatIsNotAnIpv4LiteralIsRefused() {
        assertThatThrownBy(() -> SonosSettings.parse(raw(b -> b
            .seeds(List.of("speaker.local")))))
            .hasMessageContaining("sonos.seed-ips");
        assertThatThrownBy(() -> SonosSettings.parse(raw(b -> b.seeds(Arrays.asList((String) null)))))
            .hasMessageContaining("sonos.seed-ips");
    }

    @Test
    void aMissingSeedListIsEmpty() {
        SonosSettings settings = SonosSettings.parse(raw(b -> b
            .advertise(null)
            .seeds(null)
            .household(null)
            .caps(null)
            .coordinator(null)
            .roomPins(null)
            .favouritePins(null)));

        assertThat(settings.seedIps()).isEmpty();
        assertThat(settings.household()).isEmpty();
        assertThat(settings.maxVolumePerRoom()).isEmpty();
        assertThat(settings.pins().rooms()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-hex", "0123456789ABCDEF", "0123456789abcde", "Sonos_FAKEHOUSEHOLD000000000001"})
    void aHouseholdThatIsNotAHashedIdIsRefused(String household) {
        assertThatThrownBy(() -> SonosSettings.parse(raw(b -> b
            .household(household))))
            .hasMessageContaining("sonos.household");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 21, -3})
    void aVolumeStepOutsideOneToTwentyIsRefused(int step) {
        assertThatThrownBy(() -> SonosSettings.parse(raw(b -> b.step(step)))).hasMessageContaining("sonos.volume-step");
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 101})
    void aMaxVolumeOutsideZeroToOneHundredIsRefused(int max) {
        assertThatThrownBy(() -> SonosSettings.parse(raw(b -> b.max(max)))).hasMessageContaining("sonos.max-volume");
    }

    @Test
    void aPerRoomCapNeedsAValidKeyAndAValueInRange() {
        assertThatThrownBy(() -> SonosSettings.parse(raw(b -> b.caps(Map.of("Kitchen!", 30)))))
            .hasMessageContaining("sonos.max-volume-per-room").hasMessageContaining("Kitchen!");
        assertThatThrownBy(() -> SonosSettings.parse(raw(b -> b.caps(Map.of("kitchen", 101)))))
            .hasMessageContaining("sonos.max-volume-per-room.kitchen");
    }

    @Test
    void aPerRoomCapWithNoValueIsRefusedNamingTheKeyNotANullPointer() {
        assertThatThrownBy(() -> SonosSettings.parse(raw(b -> b.caps(Collections.singletonMap("kitchen", null)))))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("sonos.max-volume-per-room.kitchen").hasMessageContaining("no value");
    }

    @Test
    void aDefaultCoordinatorMustBeAKeyWhenSet() {
        assertThatThrownBy(() -> SonosSettings.parse(raw(b -> b.coordinator("Living Room"))))
            .hasMessageContaining("sonos.default-coordinator");
        assertThat(SonosSettings.parse(raw(b -> b.coordinator("   "))).defaultCoordinator()).isNull();
    }

    @Test
    void theFavouritesRefreshMustBeFromAMinuteToADay() {
        for (Duration bad : new Duration[] {Duration.ofSeconds(59), Duration.ofDays(1).plusSeconds(1), null}) {
            assertThatThrownBy(() -> SonosSettings.parse(raw(b -> b
                .refresh(bad))))
                .hasMessageContaining("sonos.favourites-refresh");
        }
        assertThat(SonosSettings.parse(raw(b -> b
            .refresh(Duration.ofMinutes(1)))).favouritesRefresh())
            .isEqualTo(Duration.ofMinutes(1));
    }

    @Test
    void pinsAreCheckedWithTheNameOfTheirKind() {
        assertThatThrownBy(() -> SonosSettings.parse(raw(b -> b.roomPins(Map.of("lounge", "nope")))))
            .hasMessageContaining("sonos.pins.rooms");
        assertThatThrownBy(() -> SonosSettings.parse(raw(b -> b.favouritePins(Map.of("jazz", "nope")))))
            .hasMessageContaining("sonos.pins.favourites");
    }
}
