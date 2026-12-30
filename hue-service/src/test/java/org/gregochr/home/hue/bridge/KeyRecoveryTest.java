package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.hue.bridge.BridgeResult.BridgeErrors;
import org.gregochr.home.hue.bridge.BridgeResult.Ok;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.HomeState;
import org.gregochr.home.hue.catalogue.HueAvailability;
import org.gregochr.home.hue.catalogue.HueKinds;
import org.gregochr.home.hue.catalogue.Pins;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.ReportsOnline;
import org.gregochr.home.platform.core.state.ResourceState;
import org.junit.jupiter.api.Test;

/**
 * A refused app key from the real health to the real catalogue service: the bridge is reported offline and commands
 * get 503 at enqueue, and the next successful call (the probe, since no command is sent meanwhile) clears it.
 */
class KeyRecoveryTest {

    private final List<HomeState> homeReports = new ArrayList<>();
    private final CatalogueService service = new CatalogueService(Pins.NONE, new DeviceReports() {
        @Override
        public void register(ResourceId resource) {
            // Nothing to keep.
        }

        @Override
        public void report(ResourceId resource, ReportsOnline reported) {
            if (reported instanceof HomeState home) {
                homeReports.add(home);
            }
        }

        @Override
        public void occurrence(ResourceId resource, Object data) {
            // Nothing to keep.
        }
    });
    private final BridgeHealth health = new BridgeHealth(service);
    private final HueAvailability availability = new HueAvailability(service);

    private boolean commandGets503() {
        return availability.offline(HueKinds.HOME, ResourceState.EMPTY);
    }

    private HomeState lastHome() {
        return homeReports.get(homeReports.size() - 1);
    }

    @Test
    void aRefusedKeyTakesTheBridgeOfflineAndTheNextSuccessfulCallBringsItBack() {
        service.start();
        BridgeKit.caughtUp(health);
        service.cacheChanged(CacheView.empty());
        assertThat(lastHome().online()).isTrue();
        assertThat(commandGets503()).isFalse();

        health.record(new BridgeErrors<>(401, List.of("unauthorized user")));

        assertThat(lastHome().online()).isFalse();
        assertThat(lastHome().keyRejected()).isTrue();
        assertThat(commandGets503()).isTrue();

        int reportsBefore = homeReports.size();
        health.record(new Ok<>(null));

        assertThat(homeReports.size()).isGreaterThan(reportsBefore);
        assertThat(lastHome().keyRejected()).isFalse();
        assertThat(lastHome().online()).isTrue();
        assertThat(commandGets503()).isFalse();
    }
}
