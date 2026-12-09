package org.gregochr.home.platform.core.slicefixture.cycle.a;

import org.gregochr.home.platform.core.slicefixture.cycle.a.b.Inner;

/** Fixture for PackageSlicesTest: a class in package a that uses the package nested in it, which uses it back. */
public final class Outer {

    /** The dependency that closes the cycle. */
    public static final Class<?> USES = Inner.class;

    private Outer() {
    }
}
