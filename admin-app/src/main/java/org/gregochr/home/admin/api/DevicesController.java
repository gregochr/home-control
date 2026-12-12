package org.gregochr.home.admin.api;

import org.gregochr.home.admin.client.ServiceSource;
import org.gregochr.home.admin.settings.AdminSettings;
import org.gregochr.home.admin.view.DevicesPage;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.servlet.ModelAndView;

/** The Devices page. The view name is a constant, never built from the request. */
@Controller
class DevicesController {

    private final ServiceSource source;
    private final AdminSettings settings;

    DevicesController(ServiceSource source, AdminSettings settings) {
        this.source = source;
        this.settings = settings;
    }

    @GetMapping("/")
    ModelAndView devices() {
        return new ModelAndView("devices", DevicesPage.of(source.devices(), settings.refreshSeconds()).model());
    }
}
