package org.gregochr.home.sonos.device;

/** Why an answer was no use. */
public enum BadReason {

    /** An HTTP status that is neither success nor a UPnP fault. */
    HTTP_STATUS,

    /** The body went over the cap. */
    TOO_LARGE,

    /** The body was not the document it should have been. */
    UNPARSEABLE,

    /** The document was refused: a DOCTYPE, or more nesting or elements than allowed. */
    XML_REJECTED,

    /** The connection reset on a call that must not be repeated, so the speaker may have acted. */
    CONNECTION_RESET,

    /** The exchange failed for a reason that says nothing about reachability. */
    TRANSPORT_FAILURE
}
