package org.gregochr.home.platform.core.slicefixture.cycle;

import org.gregochr.home.platform.core.slicefixture.cycle.sub.Leaf;

/** Fixture for PackageSlicesTest: a class in the root package that uses a sub-package, which uses it back. */
public final class Root {

    /** The dependency that closes the cycle. */
    public static final Class<?> USES = Leaf.class;

    private Root() {
    }
}
