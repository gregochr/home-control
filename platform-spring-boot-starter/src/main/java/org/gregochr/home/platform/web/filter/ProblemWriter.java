package org.gregochr.home.platform.web.filter;

import java.io.IOException;
import java.util.Objects;

import jakarta.servlet.http.HttpServletResponse;

import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.web.problem.ProblemResponses;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes a problem straight to a servlet response, for filters, which run before Spring MVC's error handling can.
 * It uses the application's own {@link JsonMapper} and the same headers as {@link ProblemResponses}, so the
 * response is the one a controller would have returned.
 */
public final class ProblemWriter {

    private final JsonMapper mapper;

    /**
     * Creates a writer.
     *
     * @param mapper the application's Jackson 3 mapper
     */
    public ProblemWriter(JsonMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    /**
     * Writes the problem as the whole response.
     *
     * @param response the response, which must not be committed
     * @param problem the problem
     * @throws IOException if the client is gone
     */
    public void write(HttpServletResponse response, Problem problem) throws IOException {
        response.setStatus(problem.status());
        ProblemResponses.headers(problem.type())
            .forEach((name, values) -> values.forEach(value -> response.addHeader(name, value)));
        response.getOutputStream().write(mapper.writeValueAsBytes(EventCodec.ProblemWire.of(problem)));
    }
}
