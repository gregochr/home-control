package org.gregochr.home.sonos.upnp;

import org.gregochr.home.sonos.device.BadReason;

/** Why a document from a speaker was not accepted. */
public enum Rejection {

    /** It declared a DOCTYPE, whether or not the DOCTYPE declared entities. */
    DTD(BadReason.XML_REJECTED),

    /** It nested elements more deeply than {@link SecureXml#MAX_DEPTH}. */
    TOO_DEEP(BadReason.XML_REJECTED),

    /** It held more elements than {@link SecureXml#MAX_ELEMENTS}. */
    TOO_MANY_ELEMENTS(BadReason.XML_REJECTED),

    /** It was not well-formed XML. */
    MALFORMED(BadReason.UNPARSEABLE),

    /** It was well-formed, but not the document that was expected. */
    UNEXPECTED_STRUCTURE(BadReason.UNPARSEABLE);

    private final BadReason badReason;

    Rejection(BadReason badReason) {
        this.badReason = badReason;
    }

    /**
     * How a call that read such a document reports it.
     *
     * @return {@link BadReason#XML_REJECTED} for a hostile document, {@link BadReason#UNPARSEABLE} otherwise
     */
    public BadReason badReason() {
        return badReason;
    }
}
