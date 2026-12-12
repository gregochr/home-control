package org.gregochr.home.admin.api;

import org.gregochr.home.admin.client.ServiceSource;
import org.gregochr.home.admin.view.DiscoveryPage;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.servlet.ModelAndView;

/**
 * The Discovery and keys page. It reads what the Devices page reads (the catalogues for the table, the state and the
 * deck's health only for the sidebar's dots) and does not reload itself. The view name is a constant.
 */
@Controller
class DiscoveryController {

    private final ServiceSource source;

    DiscoveryController(ServiceSource source) {
        this.source = source;
    }

    @GetMapping("/discovery")
    ModelAndView discovery() {
        return new ModelAndView("discovery", DiscoveryPage.of(source.devices()).model());
    }
}
