package org.gregochr.home.archfixtures.web.svc.api;

import org.gregochr.home.platform.web.spi.ServiceDescriptor;
import org.springframework.stereotype.Component;

/** An endpoint, which may use Spring and the starter's web package. */
@Component
public final class Controller {

    /** A type of the starter's web package. */
    public ServiceDescriptor descriptor;
}
