package org.gregochr.home.admin.api;

import org.gregochr.home.admin.client.ServiceSource;
import org.gregochr.home.admin.client.ShareLinks;
import org.gregochr.home.admin.read.MusicQuery;
import org.gregochr.home.admin.view.MusicPage;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.ModelAndView;

/**
 * The Music page: the owner's list, what is wrong with its file, and a search. It does not reload itself, so that
 * lines being copied are never lost. The view name is a constant. {@code Sec-Fetch-Site} is taken so that another
 * website cannot have a search made for it ({@link MusicQuery}).
 */
@Controller
class MusicController {

    private final ServiceSource source;

    MusicController(ServiceSource source) {
        this.source = source;
    }

    @GetMapping("/music")
    ModelAndView music(@RequestParam(name = "provider", required = false) String provider,
            @RequestParam(name = "type", required = false) String type,
            @RequestParam(name = "q", required = false) String q,
            @RequestHeader(name = "Sec-Fetch-Site", required = false) String fetchSite) {
        MusicQuery query = MusicQuery.parse(provider, type, q, fetchSite, ShareLinks::isItemLink);
        return new ModelAndView("music", MusicPage.of(source.music(query)).model());
    }
}
