package org.gregochr.home.platform.core.slicefixture.cycle.sub;

import org.gregochr.home.platform.core.slicefixture.cycle.Root;

/** Fixture for PackageSlicesTest: a sub-package class that uses the root package. */
public final class Leaf {

    /** The dependency that closes the cycle. */
    public static final Class<?> USES = Root.class;

    private Leaf() {
    }
}
