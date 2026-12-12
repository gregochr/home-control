package org.gregochr.home.admin.view;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The page a request with a value the app refuses gets, with status 400 (STEP-8, 8a "as built" and 8c). It echoes
 * nothing of the request: not a parameter's name or value, not a path, not an id. It holds a fixed sentence and a link
 * back to the Devices page, and it neither reads a service nor reloads itself.
 *
 * @param frame the page frame, with no service dots
 */
public record BadRequestPage(Frame frame) {

    /**
     * Checks the frame.
     *
     * @throws NullPointerException if the frame is null
     */
    public BadRequestPage {
        Objects.requireNonNull(frame, "frame");
    }

    /**
     * Builds the page.
     *
     * @return the page
     */
    public static BadRequestPage of() {
        return new BadRequestPage(Frame.of("Bad request", "bad-request", 0, List.of()));
    }

    /**
     * Gives the model the template renders.
     *
     * @return the model
     */
    public Map<String, Object> model() {
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("frame", frame);
        return model;
    }
}
