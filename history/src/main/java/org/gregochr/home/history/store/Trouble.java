package org.gregochr.home.history.store;

/** Why the store could not do something, and so what the caller does about it. */
public enum Trouble {

    /** The disk is full, or under the free-space floor: pause, probe, then resume. */
    DISK_LOW("disk-low", false),
    /**
     * Read-only, busy, an I/O error or otherwise unable to write for now, and not known to be the disk's space:
     * pause, probe, then resume.
     */
    CANNOT_WRITE("cannot-write", false),
    /** Corrupt, or not the history's file: stop and never retry. The file is left alone. */
    BAD_FILE("bad-file", true),
    /** Written by a newer app that this one may not write to: leave it alone and read no events. */
    SCHEMA_NEWER("schema-newer", true),
    /** A read ran past its limit and was interrupted. */
    READ_TOO_SLOW("read-too-slow", false),
    /**
     * Any other error, such as the driver's native library not loading: not the disk's doing, and waiting may not
     * help.
     */
    FAULT("fault", false);

    private final String wire;
    private final boolean permanent;

    Trouble(String wire, boolean permanent) {
        this.wire = wire;
        this.permanent = permanent;
    }

    /**
     * The name a status shows.
     *
     * @return the name
     */
    public String wire() {
        return wire;
    }

    /**
     * Whether it can never get better by trying again.
     *
     * @return true for {@link #BAD_FILE} and {@link #SCHEMA_NEWER}
     */
    public boolean permanent() {
        return permanent;
    }
}
