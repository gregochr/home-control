package org.gregochr.home.music.api;

import java.util.Map;
import java.util.Optional;

import org.gregochr.home.music.library.Entry;
import org.gregochr.home.music.library.LibraryKinds;
import org.gregochr.home.music.library.LibraryService;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.platform.core.state.StateStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /v1/entries/{key}}: the state of one entry. */
@RestController
public class EntryController {

    private final LibraryService library;
    private final StateStore store;

    /**
     * Creates the controller.
     *
     * @param library holds the list
     * @param store the service's state store
     */
    public EntryController(LibraryService library, StateStore store) {
        this.library = library;
        this.store = store;
    }

    /**
     * Returns one entry's state.
     *
     * @param key the entry's key
     * @return the state, in the shape a {@code state} event carries
     * @throws CommandRejectedException 404 {@code unknown-resource} if the list has no such entry
     */
    @GetMapping("/v1/entries/{key}")
    public EventCodec.StateWire entry(@PathVariable String key) {
        ResourceState state = Optional.of(key).filter(ResourceKey::isValid).map(ResourceKey::of)
            .flatMap(library::entry).map(Entry::key).map(LibraryKinds::entry).map(store::get)
            // The entry can leave between the two looks; the store then says it has gone.
            .filter(found -> !(found.reported() instanceof GoneState))
            .orElseThrow(EntryController::unknown);
        return EventCodec.StateWire.of(state);
    }

    private static CommandRejectedException unknown() {
        return new CommandRejectedException(new Problem(ProblemType.UNKNOWN_RESOURCE, "Unknown resource",
            "The list has no such entry", Map.of()));
    }
}
