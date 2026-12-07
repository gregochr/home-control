package org.gregochr.home.sonos.device;

/** Which household the service follows. Once it is {@link #CHOSEN} it stays so for the life of the process. */
public enum HouseholdChoice {
    /** One household was chosen: the only one found, or the pinned one. */
    CHOSEN,
    /** No household has been found yet. */
    NONE_FOUND,
    /** Several were found and none was pinned, so every room is unresolved. */
    AMBIGUOUS,
    /** A household is pinned and none found matches it. */
    PIN_UNMATCHED
}
