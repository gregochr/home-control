package org.gregochr.home.archfixtures.service;

import org.gregochr.home.platform.core.state.StateStore;

/** A class of the service's root package that breaks the StateStore rule. */
public final class StoreHolder {

    /** The forbidden dependency. */
    public StateStore store;
}
