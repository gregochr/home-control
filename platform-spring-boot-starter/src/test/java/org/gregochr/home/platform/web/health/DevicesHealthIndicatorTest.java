package org.gregochr.home.platform.web.health;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.gregochr.home.platform.web.spi.DeviceStatusProvider;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;

/** The devices component is informational: it is UP whatever the devices are doing. */
@Tag("spring")
class DevicesHealthIndicatorTest {

    @Test
    void withoutAProviderItIsUpWithNoDetails() {
        Health health = new DevicesHealthIndicator(() -> null).health();
        assertThat(health.getStatus()).isEqualTo(Status.UP);
        assertThat(health.getDetails()).isEmpty();
    }

    @Test
    void aProvidersSummaryIsCarriedAsDetailsAndOfflineDevicesStayUp() {
        DeviceStatusProvider provider = () -> Map.of("bridge", "offline");
        Health health = new DevicesHealthIndicator(() -> provider).health();
        assertThat(health.getStatus()).isEqualTo(Status.UP);
        assertThat(health.getDetails()).containsEntry("bridge", "offline");
    }

    @Test
    void aProviderThatFailsStillLeavesItUpWithoutDetails() {
        DeviceStatusProvider provider = () -> {
            throw new IllegalStateException("cannot ask");
        };
        Health health = new DevicesHealthIndicator(() -> provider).health();
        assertThat(health.getStatus()).isEqualTo(Status.UP);
        assertThat(health.getDetails()).isEmpty();
    }
}
