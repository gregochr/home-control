package org.gregochr.home.archfixtures.ramp;

import org.gregochr.home.platform.core.time.Deadline;

/** Stands in for a class of the ramp maths that reaches another platform package, which the ramp rule forbids. */
public final class Offender {

    /** The forbidden dependency: a platform type outside the ramp package. */
    public Deadline deadline;
}
