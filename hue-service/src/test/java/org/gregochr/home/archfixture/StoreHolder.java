package org.gregochr.home.archfixture;

import org.gregochr.home.platform.core.state.StateStore;

/** A class that breaks the StateStore rule, for the tests that show the rule catches it. */
public final class StoreHolder {

    /** The forbidden dependency. */
    public StateStore store;
}
