package org.gregochr.home.hue.api;

import org.gregochr.home.hue.catalogue.CatalogueBody;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /v1/catalogue}: every room, zone, scene and light, with its key and opaque id. It is served from the
 * catalogue the service already holds, so a read never causes bridge traffic.
 */
@RestController
public class CatalogueController {

    private final CatalogueService service;

    /**
     * Creates the controller.
     *
     * @param service the service that holds the catalogue
     */
    public CatalogueController(CatalogueService service) {
        this.service = service;
    }

    /**
     * Returns the catalogue.
     *
     * @return the catalogue
     * @throws org.gregochr.home.platform.core.problem.CommandRejectedException 503 {@code device-offline} before
     *     the bridge has been read for the first time
     */
    @GetMapping("/v1/catalogue")
    public CatalogueBody catalogue() {
        return service.catalogueBody();
    }
}
