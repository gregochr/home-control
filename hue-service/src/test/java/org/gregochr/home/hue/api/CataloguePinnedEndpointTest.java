package org.gregochr.home.hue.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Path;

import org.gregochr.home.hue.bridge.BridgeClient;
import org.gregochr.home.hue.bridge.BridgeMonitor;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.HueIds;
import org.gregochr.home.hue.config.HueServiceApplication;
import org.gregochr.home.hue.config.StubBeans;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** {@code GET /v1/catalogue} says, for every kind, which keys came from a pin in the configuration. */
@Tag("spring")
@SpringBootTest(classes = HueServiceApplication.class, properties = {"hue.bridge-ip=127.0.0.1",
    "hue.bridge-id=0000000000000000"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(StubBeans.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
class CataloguePinnedEndpointTest {

    private static final Path KEY = StubBeans.keyFile();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("hue.app-key-file", KEY::toString);
        registry.add("hue.pins.rooms.lounge", () -> HueIds.of(Fx.id(10)));
        registry.add("hue.pins.zones.upstairs", () -> HueIds.of(Fx.id(12)));
        registry.add("hue.pins.scenes.movie", () -> HueIds.of(Fx.id(308)));
        registry.add("hue.pins.lights.lamp", () -> HueIds.of(Fx.id(100)));
    }

    @MockitoBean
    private BridgeMonitor monitor;

    @MockitoBean
    private BridgeClient client;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private CatalogueService service;

    @Test
    void aPinnedEntryOfEveryKindIsPinnedAndADerivedOneIsNot() throws Exception {
        service.cacheChanged(Fx.view());

        mvc.perform(get("/v1/catalogue")).andExpect(status().isOk())
            .andExpect(jsonPath("$.rooms[0].key").value("lounge"))
            .andExpect(jsonPath("$.rooms[0].pinned").value(true))
            .andExpect(jsonPath("$.zones[0].key").value("upstairs"))
            .andExpect(jsonPath("$.zones[0].pinned").value(true))
            .andExpect(jsonPath("$.zones[1].key").value("zone_a"))
            .andExpect(jsonPath("$.zones[1].pinned").value(false))
            .andExpect(jsonPath("$.scenes[?(@.key == 'movie')].pinned").value(true))
            .andExpect(jsonPath("$.scenes[?(@.key == 'lounge_scene_1')].pinned").value(false))
            .andExpect(jsonPath("$.lights[?(@.key == 'lamp')].pinned").value(true))
            .andExpect(jsonPath("$.lights[?(@.key == 'light_2')].pinned").value(false));
    }
}
