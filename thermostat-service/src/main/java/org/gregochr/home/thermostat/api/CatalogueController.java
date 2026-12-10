package org.gregochr.home.thermostat.api;

import org.gregochr.home.thermostat.zone.ThermostatProblems;
import org.gregochr.home.thermostat.zone.ZoneCatalogue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /v1/catalogue}: every zone and schedule, with its key. */
@RestController
public class CatalogueController {

    private final ZoneCatalogue catalogue;

    /**
     * Creates the controller.
     *
     * @param catalogue the zones
     */
    public CatalogueController(ZoneCatalogue catalogue) {
        this.catalogue = catalogue;
    }

    /**
     * Returns the catalogue.
     *
     * @return the catalogue
     */
    @GetMapping("/v1/catalogue")
    public ZoneCatalogue.Body catalogue() {
        if (!catalogue.online()) {
            throw ThermostatProblems.offline();
        }
        return catalogue.body();
    }
}
