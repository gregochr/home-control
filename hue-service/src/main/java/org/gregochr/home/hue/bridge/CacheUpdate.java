package org.gregochr.home.hue.bridge;

/** What replacing the cache with a full read came to. */
public enum CacheUpdate {

    /** The read was the configured bridge and is now the cache. */
    REPLACED,

    /**
     * The read named a different bridge, or none. It counts as a TLS identity failure: the cache is not replaced
     * and the client backs off.
     */
    IDENTITY_MISMATCH
}
