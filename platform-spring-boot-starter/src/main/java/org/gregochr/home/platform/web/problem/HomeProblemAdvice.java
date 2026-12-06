package org.gregochr.home.platform.web.problem;

import java.util.Map;

import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Every error a handler or the framework raises becomes RFC 9457 problem JSON with one of our {@code urn:} types.
 *
 * <p>Extending {@link ResponseEntityExceptionHandler} makes Boot's own problem-details handler back off, and
 * covers the framework's 400, 404, 405, 406 and 415 in one place. {@link CommandRejectedException} carries its own
 * problem; anything else unexpected is 500 {@code internal}, with no message and no trace in the response (the
 * trace goes to the log).
 */
@RestControllerAdvice
public class HomeProblemAdvice extends ResponseEntityExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(HomeProblemAdvice.class);

    /**
     * Reports a request or command that was refused.
     *
     * @param ex the refusal
     * @return the problem the refusal carries
     */
    @ExceptionHandler(CommandRejectedException.class)
    public ResponseEntity<Object> rejected(CommandRejectedException ex) {
        return ProblemResponses.entity(ex.problem());
    }

    /**
     * Reports a body that grew past the limit while it was read.
     *
     * @param ex the overflow
     * @return 413
     */
    @ExceptionHandler(BodyLimitExceededException.class)
    public ResponseEntity<Object> bodyTooLarge(BodyLimitExceededException ex) {
        return ProblemResponses.entity(tooLarge(ex));
    }

    /**
     * Reports anything unexpected as 500, logging the cause here and keeping it out of the response.
     *
     * @param ex the failure
     * @return 500 {@code internal}
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Object> unexpected(Exception ex) {
        LOG.error("Unhandled exception in a request", ex);
        return ProblemResponses.entity(ProblemResponses.internal());
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        for (Throwable cause = ex.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof BodyLimitExceededException tooLarge) {
                return ProblemResponses.entity(tooLarge(tooLarge));
            }
        }
        return super.handleHttpMessageNotReadable(ex, headers, status, request);
    }

    /**
     * The funnel for every framework error: whatever status and body Spring chose, the response is one of our
     * problems. Headers Spring set, such as {@code Allow} on a 405, are kept.
     */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        String detail = body instanceof ProblemDetail springProblem ? springProblem.getDetail() : null;
        Problem problem = ProblemResponses.framework(status.value(), detail);
        HttpHeaders merged = new HttpHeaders();
        if (headers != null) {
            merged.putAll(headers);
        }
        merged.putAll(ProblemResponses.headers(problem.type()));
        return ResponseEntity.status(problem.status()).headers(merged).body(EventCodec.ProblemWire.of(problem));
    }

    private static Problem tooLarge(BodyLimitExceededException ex) {
        return new Problem(ProblemType.PAYLOAD_TOO_LARGE, "Payload too large", ex.getMessage(), Map.of());
    }
}
