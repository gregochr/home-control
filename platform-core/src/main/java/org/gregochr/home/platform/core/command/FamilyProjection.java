package org.gregochr.home.platform.core.command;

/**
 * How a service reads a command family out of a resource's reported state. Both methods run under the queue lock:
 * they must be pure and non-blocking, and return the same answer for equal arguments.
 */
public interface FamilyProjection {

    /**
     * Reads a family's current value out of the reported state.
     *
     * @param reportedState the resource's reported state record, or null if nothing was reported yet
     * @param family the family
     * @return the family's value, or null if unknown
     */
    Object reported(Object reportedState, CommandFamily family);

    /**
     * Tells whether a device report matches a settling value. The service decides what "matches" means, so that
     * rounding (a brightness of 49.8 against 50) does not defeat settling.
     *
     * @param family the family
     * @param settling the settling value
     * @param reported the family's value in the new report, from {@link #reported}
     * @return true if the report shows the settling value
     */
    boolean settledBy(CommandFamily family, Object settling, Object reported);
}
