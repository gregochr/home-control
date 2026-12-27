package org.gregochr.home.music.api;

import org.gregochr.home.music.library.CatalogueBody;
import org.gregochr.home.music.library.LibraryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /v1/catalogue}: the entries, and the providers with what each can search. */
@RestController
public class CatalogueController {

    private final LibraryService library;

    /**
     * Creates the controller.
     *
     * @param library holds the list
     */
    public CatalogueController(LibraryService library) {
        this.library = library;
    }

    /**
     * Returns the catalogue. It reads nothing from the file.
     *
     * @return the catalogue
     */
    @GetMapping("/v1/catalogue")
    public CatalogueBody catalogue() {
        return library.catalogue();
    }
}
