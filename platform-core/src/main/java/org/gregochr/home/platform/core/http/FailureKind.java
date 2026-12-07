package org.gregochr.home.platform.core.http;

/** What a failed HTTP exchange meant, read from the cause chain. TLS is not here: a caller that cares looks. */
public enum FailureKind {

    /** The peer refused the connection. */
    CONNECT_REFUSED,

    /** No route to the peer, an unresolved address, or a connect that timed out. */
    NO_ROUTE,

    /** The connection was reset, closed or ended early. */
    RESET,

    /** Anything else. */
    OTHER
}
