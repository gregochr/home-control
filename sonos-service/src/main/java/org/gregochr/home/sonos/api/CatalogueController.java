package org.gregochr.home.sonos.api;

import org.gregochr.home.sonos.room.CatalogueBody;
import org.gregochr.home.sonos.room.RoomStates;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /v1/catalogue}: the rooms, favourites and households, with their keys and opaque ids. It is served from
 * what the service already holds, so a read never causes speaker traffic.
 */
@RestController
public class CatalogueController {

    private final RoomStates states;

    /**
     * Creates the controller.
     *
     * @param states the assembler that holds the catalogue
     */
    public CatalogueController(RoomStates states) {
        this.states = states;
    }

    /**
     * Returns the catalogue.
     *
     * @return the catalogue
     */
    @GetMapping("/v1/catalogue")
    public CatalogueBody catalogue() {
        return states.catalogueBody();
    }
}
