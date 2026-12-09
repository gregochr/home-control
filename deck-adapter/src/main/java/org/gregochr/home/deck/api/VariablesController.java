package org.gregochr.home.deck.api;

import java.util.List;
import java.util.Map;

import org.gregochr.home.deck.companion.PushStatus;
import org.gregochr.home.deck.companion.Pusher;
import org.gregochr.home.deck.deck.DeckLayout;
import org.gregochr.home.deck.deck.VariableList;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /v1/variables}: every Companion custom variable the configuration produces and where its push stands
 * (STEP-5 5b). Names and statuses only, never a value; it lists every name even with the services and Companion
 * down, so the owner can create the variables before anything else runs. It is served on {@code 127.0.0.1} only,
 * through the platform's ordinary filters (the Host check, no {@code Origin}). It holds no rule: the list is
 * {@link VariableList}, the status is the pusher's.
 */
@RestController
class VariablesController {

    private final DeckLayout layout;
    private final Pusher pusher;

    VariablesController(DeckLayout layout, Pusher pusher) {
        this.layout = layout;
        this.pusher = pusher;
    }

    /**
     * The response body.
     *
     * @param variables every variable, sorted by name
     */
    public record Variables(List<VariableList.Entry> variables) {
    }

    @GetMapping(path = "/v1/variables", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Variables> variables() {
        Map<String, PushStatus> statuses = pusher.statuses();
        List<VariableList.Entry> entries = VariableList.of(layout, name -> statuses.get(name).wire());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Variables(entries));
    }
}
