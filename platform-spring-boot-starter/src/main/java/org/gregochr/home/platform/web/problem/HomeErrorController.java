package org.gregochr.home.platform.web.problem;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;

/**
 * Renders {@code /error} as problem JSON, so a failure outside the dispatcher servlet (a filter, the container)
 * isn't Boot's default {@code {timestamp, status, error, path}} body. The container forwards here with the status
 * in a request attribute; a direct request has none, so it is a 404.
 *
 * <p>A {@link BodyOverflow body overflow} that escaped a filter (a chunked form body read by Spring's form filter)
 * arrives as the {@code ERROR_EXCEPTION} attribute, and is 413 {@code payload-too-large}.
 *
 * <p>The container keeps the original method when it forwards, so every method is mapped. Each has a mapping of its
 * own, so none of them is an unrestricted {@code @RequestMapping}.
 */
@Controller
public class HomeErrorController implements ErrorController {

    private static final String PATH = "/error";

    /**
     * Describes the error the container forwarded after a GET (or HEAD).
     *
     * @param request the forwarded request
     * @return the problem, with the status the container chose
     */
    @GetMapping(PATH)
    public ResponseEntity<Object> get(HttpServletRequest request) {
        return render(request);
    }

    /**
     * Describes the error the container forwarded after a POST.
     *
     * @param request the forwarded request
     * @return the problem, with the status the container chose
     */
    @PostMapping(PATH)
    public ResponseEntity<Object> post(HttpServletRequest request) {
        return render(request);
    }

    /**
     * Describes the error the container forwarded after a PUT.
     *
     * @param request the forwarded request
     * @return the problem, with the status the container chose
     */
    @PutMapping(PATH)
    public ResponseEntity<Object> put(HttpServletRequest request) {
        return render(request);
    }

    /**
     * Describes the error the container forwarded after a PATCH.
     *
     * @param request the forwarded request
     * @return the problem, with the status the container chose
     */
    @PatchMapping(PATH)
    public ResponseEntity<Object> patch(HttpServletRequest request) {
        return render(request);
    }

    /**
     * Describes the error the container forwarded after a DELETE.
     *
     * @param request the forwarded request
     * @return the problem, with the status the container chose
     */
    @DeleteMapping(PATH)
    public ResponseEntity<Object> delete(HttpServletRequest request) {
        return render(request);
    }

    /**
     * Describes the error the container forwarded after an OPTIONS.
     *
     * @param request the forwarded request
     * @return the problem, with the status the container chose
     */
    @RequestMapping(path = PATH, method = RequestMethod.OPTIONS)
    public ResponseEntity<Object> options(HttpServletRequest request) {
        return render(request);
    }

    private static ResponseEntity<Object> render(HttpServletRequest request) {
        if (request.getAttribute(RequestDispatcher.ERROR_EXCEPTION) instanceof Throwable failure
                && BodyOverflow.in(failure)) {
            return ProblemResponses.entity(BodyOverflow.problem());
        }
        Object status = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        int code = status instanceof Integer number ? number : 404;
        return ProblemResponses.entity(ProblemResponses.framework(code, null));
    }
}
