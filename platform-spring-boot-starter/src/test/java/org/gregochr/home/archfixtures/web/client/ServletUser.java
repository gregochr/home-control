package org.gregochr.home.archfixtures.web.client;

import jakarta.servlet.http.HttpServletRequest;

/** A client that uses the servlet API, which only a client with a web page of its own may. */
public final class ServletUser {

    /** The servlet type. */
    public HttpServletRequest request;
}
