package org.gregochr.home.platform.web.health;

import java.util.function.Supplier;

import org.gregochr.home.platform.web.spi.DeviceStatusProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;

/**
 * The informational {@code devices} health component. It <strong>always reports UP</strong>: an unplugged speaker
 * or an offline bridge can't be fixed by a restart, so it must never turn a container unhealthy. Device
 * reachability is state, served by {@code /v1/state}; this only carries a service's own summary, and Boot's default
 * of never showing health details keeps even that off the wire.
 */
public final class DevicesHealthIndicator implements HealthIndicator {

    private static final Logger LOG = LoggerFactory.getLogger(DevicesHealthIndicator.class);

    private final Supplier<DeviceStatusProvider> provider;

    /**
     * Creates the indicator.
     *
     * @param provider finds the service's provider when asked; it may return null if the service has none
     */
    public DevicesHealthIndicator(Supplier<DeviceStatusProvider> provider) {
        this.provider = provider;
    }

    @Override
    public Health health() {
        Health.Builder up = Health.up();
        DeviceStatusProvider found = provider.get();
        if (found != null) {
            try {
                up.withDetails(found.devices());
            } catch (RuntimeException e) {
                LOG.warn("The device status provider failed; reporting UP without details", e);
            }
        }
        return up.build();
    }
}
