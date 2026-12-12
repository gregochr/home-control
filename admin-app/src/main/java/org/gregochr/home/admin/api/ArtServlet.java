package org.gregochr.home.admin.api;

import java.io.IOException;
import java.util.function.BiFunction;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.gregochr.home.admin.client.ArtHeaders;
import org.gregochr.home.admin.client.ArtRelay;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Serves {@code GET /art/sonos/rooms/{room}?v=<art id>} and {@code GET /art/sonos/favourites/{alias}?v=<art id>}
 * (STEP-8 8d). It is a servlet of its own, mapped to {@code /art/*} and never reached through Spring MVC, because
 * Spring logs the path, the query and the handler's arguments of a request it dispatches (at DEBUG and TRACE), and an
 * art id must never reach a log line. The only line written is a fixed DEBUG one for a client that went away.
 * Every rule is {@link ArtRelay}'s and every header is
 * {@link ArtHeaders}'; this only carries the request in and the answer out.
 *
 * <p>The answer is written with {@code setStatus} and never {@code sendError}, so a failure is an empty 404 and not
 * the error page's problem JSON, and every header is set with {@code setHeader}, replacing the page's own
 * {@code Content-Security-Policy} and {@code Cache-Control} so that each appears once. Only {@code GET} and
 * {@code HEAD} are answered; any other method is an empty 405.
 */
public final class ArtServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;
    private static final Logger LOG = LoggerFactory.getLogger(ArtServlet.class);

    private final transient BiFunction<String, String, ArtRelay.Answer> relay;

    /**
     * Creates the servlet.
     *
     * @param relay what fetches and checks the images, given the path below {@code /art} and the query string
     */
    public ArtServlet(BiFunction<String, String, ArtRelay.Answer> relay) {
        this.relay = relay;
    }

    @Override
    protected void service(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        if ("GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod())) {
            super.service(request, response);
        } else {
            ArtHeaders.of(new ArtRelay.Answer.NotFound()).forEach(response::setHeader);
            response.setHeader("Allow", "GET, HEAD");
            response.setStatus(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
        }
    }

    /**
     * Asks the relay. Whatever it throws is a 404 and nothing else: an exception that left the servlet would become a
     * 500 and an error dispatch, which would answer with the page's headers and could log the query, the art id.
     */
    private ArtRelay.Answer answerFor(HttpServletRequest request) {
        try {
            return relay.apply(request.getPathInfo(), request.getQueryString());
        } catch (RuntimeException e) {
            return new ArtRelay.Answer.NotFound();
        }
    }

    /**
     * Writes the image. A browser that went away mid-write is normal, so it is a fixed DEBUG line and no more: never
     * the exception, whose message may name the request, and never the id.
     */
    private static void write(HttpServletResponse response, byte[] bytes) {
        try {
            response.getOutputStream().write(bytes);
        } catch (IOException e) {
            LOG.debug("Art not written: the client went away");
        }
    }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        ArtRelay.Answer answer = answerFor(request);
        ArtHeaders.of(answer).forEach(response::setHeader);
        switch (answer) {
            case ArtRelay.Answer.Image image -> {
                response.setStatus(HttpServletResponse.SC_OK);
                write(response, image.bytes());
            }
            case ArtRelay.Answer.NotFound _ -> response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        }
    }
}
