package org.gregochr.home.archfixtures.service;

/** A class a rule names as allowed to use {@link Target}, by its exact name. */
public final class Helper {

    /** The dependency the helper is allowed. */
    public Target target;

    /** A nested class of the helper: it is not the helper, so it is not allowed the dependency. */
    public static final class Inner {

        /** The forbidden dependency. */
        public Target target;
    }
}
