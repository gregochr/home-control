package org.gregochr.home.archfixtures.web.svc.config;

import org.gregochr.home.platform.web.spi.ServiceDescriptor;
import org.springframework.stereotype.Component;

/** The service's wiring, which may use Spring and the starter's web package. */
@Component
public final class Wiring {

    /** A type of the starter's web package. */
    public ServiceDescriptor descriptor;
}
