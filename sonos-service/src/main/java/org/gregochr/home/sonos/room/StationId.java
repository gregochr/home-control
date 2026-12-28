package org.gregochr.home.sonos.room;

/**
 * A station's own identity, which everything the relay has learned is kept by. Only {@link StationIds} makes one, so
 * that a favourite's id cannot be passed where an identity is meant.
 */
public final class StationId {

    private final String value;
    private final boolean shared;

    StationId(String value, boolean shared) {
        this.value = value;
        this.shared = shared;
    }

    /** Whether the identity is the station's own, which favourites can share, rather than one favourite's. */
    boolean shared() {
        return shared;
    }

    String value() {
        return value;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof StationId id && value.equals(id.value) && shared == id.shared;
    }

    @Override
    public int hashCode() {
        return value.hashCode();
    }

    @Override
    public String toString() {
        return "StationId[" + value + "]";
    }
}
