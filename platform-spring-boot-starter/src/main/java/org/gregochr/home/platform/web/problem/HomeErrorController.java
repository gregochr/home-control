package org.gregochr.home.platform.web.problem;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Renders {@code /error} as problem JSON, so a failure outside the dispatcher servlet (a filter, the container)
 * isn't Boot's default {@code {timestamp, status, error, path}} body. The container forwards here with the status
 * in a request attribute; a direct request has none, so it is a 404.
 */
@Controller
public class HomeErrorController implements ErrorController {

    /**
     * Describes the error the container forwarded.
     *
     * @param request the forwarded request
     * @return the problem, with the status the container chose
     */
    @RequestMapping("/error")
    public ResponseEntity<Object> error(HttpServletRequest request) {
        Object status = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        int code = status instanceof Integer number ? number : 404;
        return ProblemResponses.entity(ProblemResponses.framework(code, null));
    }
}
