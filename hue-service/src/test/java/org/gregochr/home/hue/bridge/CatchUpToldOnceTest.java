package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.GroupState;
import org.gregochr.home.hue.catalogue.Pins;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.ReportsOnline;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

/**
 * A catch-up gives the values read and the fact that they are heard in one step (ADR-0045): another publisher that
 * comes after any one thing the service is told never says what was held over the gap as known.
 */
class CatchUpToldOnceTest {

    private static final double CORRECTED = 3.5;

    private final List<ReportsOnline> reported = new ArrayList<>();
    private final CatalogueService service = new CatalogueService(Pins.NONE, new DeviceReports() {
        @Override
        public void register(ResourceId resource) {
        }

        @Override
        public void report(ResourceId resource, ReportsOnline state) {
            reported.add(state);
        }

        @Override
        public void occurrence(ResourceId resource, Object data) {
        }
    });
    /** The service, with a report of its own made after each thing it is told. */
    private final BridgeStatusListener between = (BridgeStatusListener) Proxy.newProxyInstance(
        BridgeStatusListener.class.getClassLoader(), new Class<?>[] {BridgeStatusListener.class},
        (proxy, method, args) -> {
            Object answer = method.invoke(service, args);
            service.tlsAnswered();
            return answer;
        });
    private final BridgeHealth health = new BridgeHealth(between);

    @Test
    void whatWasHeldOverAGapIsNotSaidAsKnownBetweenTheCatchUpAndItsValues() {
        service.start();
        BridgeKit.caughtUp(health, Fx::view, health.connection());
        health.streamLost();
        int before = reported.size();

        BridgeKit.caughtUp(health, CatchUpToldOnceTest::corrected, health.connection());

        assertThat(reported.subList(before, reported.size()))
            .filteredOn(GroupState.class::isInstance)
            .map(GroupState.class::cast)
            .filteredOn(group -> !group.unknown().names().contains("brightness") && group.brightness() != null)
            .isNotEmpty()
            .allSatisfy(group -> assertThat((double) group.brightness()).isEqualTo(CORRECTED));
    }

    private static CacheView corrected() {
        return Fx.changed(data -> data.forEach(resource -> {
            if ("grouped_light".equals(resource.path("type").asString())) {
                ((ObjectNode) resource).putObject("dimming").put("brightness", CORRECTED);
            }
        }));
    }
}
