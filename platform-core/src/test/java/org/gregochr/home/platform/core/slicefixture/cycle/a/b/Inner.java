package org.gregochr.home.platform.core.slicefixture.cycle.a.b;

import org.gregochr.home.platform.core.slicefixture.cycle.a.Outer;

/** Fixture for PackageSlicesTest: a class in package a.b that uses its parent package a. */
public final class Inner {

    /** The dependency that closes the cycle. */
    public static final Class<?> USES = Outer.class;

    private Inner() {
    }
}
