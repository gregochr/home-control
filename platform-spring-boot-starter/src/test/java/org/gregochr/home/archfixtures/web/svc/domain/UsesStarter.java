package org.gregochr.home.archfixtures.web.svc.domain;

import org.gregochr.home.platform.web.spi.ServiceDescriptor;

/** A class outside {@code api} and {@code config} that uses the starter's web package. */
public final class UsesStarter {

    /** The forbidden dependency. */
    public ServiceDescriptor descriptor;
}
