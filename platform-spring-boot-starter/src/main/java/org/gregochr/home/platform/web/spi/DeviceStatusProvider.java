package org.gregochr.home.platform.web.spi;

import java.util.Map;

/**
 * Optional: a service describes how many of its devices are reachable for the informational {@code devices} health
 * component. The component always reports UP, whatever this says, and Boot's default of never showing health
 * details means the map is not served unless an operator turns details on. Never put addresses in it.
 */
@FunctionalInterface
public interface DeviceStatusProvider {

    /**
     * Describes device reachability.
     *
     * @return counts and flags, such as {@code online: 3}; never addresses or identifiers
     */
    Map<String, Object> devices();
}
