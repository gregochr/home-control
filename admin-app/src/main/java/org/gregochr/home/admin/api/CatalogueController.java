package org.gregochr.home.admin.api;

import org.gregochr.home.admin.client.ServiceSource;
import org.gregochr.home.admin.settings.AdminSettings;
import org.gregochr.home.admin.view.CataloguePage;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.servlet.ModelAndView;

/**
 * The Favourites and scenes page. It reads what the Devices page reads (both catalogues, the state for the active
 * scene and the dots) and reloads itself as that page does. The view name is a constant.
 */
@Controller
class CatalogueController {

    private final ServiceSource source;
    private final AdminSettings settings;

    CatalogueController(ServiceSource source, AdminSettings settings) {
        this.source = source;
        this.settings = settings;
    }

    @GetMapping("/catalogue")
    ModelAndView catalogue() {
        return new ModelAndView("catalogue", CataloguePage.of(source.devices(), settings.refreshSeconds()).model());
    }
}
