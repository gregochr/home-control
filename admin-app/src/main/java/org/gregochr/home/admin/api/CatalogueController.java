package org.gregochr.home.admin.api;

import org.gregochr.home.admin.client.ServiceSource;
import org.gregochr.home.admin.view.CataloguePage;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.servlet.ModelAndView;

/**
 * The Favourites and scenes page. It reads what the Devices page reads (both catalogues, the state for the active
 * scene and the dots) and does not refresh itself, so that a request being copied is never lost; it has a Reload link
 * instead. The view name is a constant.
 */
@Controller
class CatalogueController {

    private final ServiceSource source;

    CatalogueController(ServiceSource source) {
        this.source = source;
    }

    @GetMapping("/catalogue")
    ModelAndView catalogue() {
        return new ModelAndView("catalogue", CataloguePage.of(source.devices()).model());
    }
}
