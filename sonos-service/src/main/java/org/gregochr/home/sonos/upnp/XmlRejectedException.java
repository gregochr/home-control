package org.gregochr.home.sonos.upnp;

import java.util.Objects;

/**
 * A document from a speaker was not accepted. The message is fixed, and the parser's own exception is never
 * attached: either could quote the document, and a document can carry music-service tokens, so nothing about
 * one may reach a log line or a problem's detail.
 */
public final class XmlRejectedException extends Exception {

    private static final long serialVersionUID = 1L;

    private final Rejection rejection;

    /**
     * Creates the exception.
     *
     * @param rejection why the document was not accepted
     */
    public XmlRejectedException(Rejection rejection) {
        super("Document rejected: " + Objects.requireNonNull(rejection, "rejection"));
        this.rejection = rejection;
    }

    /**
     * Why the document was not accepted.
     *
     * @return the reason
     */
    public Rejection rejection() {
        return rejection;
    }
}
