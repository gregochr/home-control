package org.gregochr.home.admin.api;

import org.gregochr.home.admin.client.ServiceSource;
import org.gregochr.home.admin.read.CommandsQuery;
import org.gregochr.home.admin.settings.AdminSettings;
import org.gregochr.home.admin.view.BadRequestPage;
import org.gregochr.home.admin.view.CommandsPage;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.ModelAndView;

/**
 * The Commands page. The view names are constants, never built from the request. Every query parameter is taken as
 * text and checked by {@link CommandsQuery}; a value it refuses is the 400 page, which echoes nothing, and never an
 * exception (an exception would be problem JSON, which is right for the services and wrong for a page).
 */
@Controller
class CommandsController {

    private final ServiceSource source;
    private final AdminSettings settings;

    CommandsController(ServiceSource source, AdminSettings settings) {
        this.source = source;
        this.settings = settings;
    }

    @GetMapping("/commands")
    ModelAndView commands(@RequestParam(name = "service", required = false) String service,
            @RequestParam(name = "status", required = false) String status,
            @RequestParam(name = "client", required = false) String client,
            @RequestParam(name = "resource", required = false) String resource,
            @RequestParam(name = "id", required = false) String id) {
        return CommandsQuery.parse(service, status, client, resource, id).map(this::page)
            .orElseGet(CommandsController::badRequest);
    }

    private ModelAndView page(CommandsQuery query) {
        return new ModelAndView("commands",
            CommandsPage.of(source.commands(query), settings.refreshSeconds()).model());
    }

    private static ModelAndView badRequest() {
        return new ModelAndView("bad-request", BadRequestPage.of().model(), HttpStatus.BAD_REQUEST);
    }
}
