package org.gregochr.home.hue.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.mockito.Mockito.verifyNoInteractions;

import java.nio.file.Path;

import org.gregochr.home.hue.bridge.BridgeClient;
import org.gregochr.home.hue.bridge.BridgeMonitor;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.config.HueServiceApplication;
import org.gregochr.home.hue.config.StubBeans;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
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

/** {@code GET /v1/catalogue}: 503 until the bridge has been read, then the whole catalogue, from the cache only. */
@Tag("spring")
@SpringBootTest(classes = HueServiceApplication.class, properties = {"hue.bridge-ip=127.0.0.1",
    "hue.bridge-id=0000000000000000"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(StubBeans.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class CatalogueEndpointTest {

    private static final Path KEY = StubBeans.keyFile();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("hue.app-key-file", KEY::toString);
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
    @Order(1)
    void beforeTheBridgeHasBeenReadTheCatalogueIs503DeviceOffline() throws Exception {
        mvc.perform(get("/v1/catalogue")).andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.type").value("urn:home-control:problem:device-offline"))
            .andExpect(header().string("Content-Type", "application/problem+json"));
    }

    @Test
    @Order(2)
    void afterTheReadItListsRoomsZonesScenesAndLightsWithTheirKeysAndIds() throws Exception {
        service.cacheChanged(Fx.view());
        mvc.perform(get("/v1/catalogue")).andExpect(status().isOk())
            .andExpect(jsonPath("$.rooms.length()").value(1)).andExpect(jsonPath("$.rooms[0].key").value("room_1"))
            .andExpect(jsonPath("$.rooms[0].id").value(org.hamcrest.Matchers.matchesPattern("[0-9a-f]{16}")))
            .andExpect(jsonPath("$.rooms[0].name").value("Room 1"))
            .andExpect(jsonPath("$.rooms[0].lights.length()").value(4))
            .andExpect(jsonPath("$.zones.length()").value(3))
            .andExpect(jsonPath("$.zones[0].key").value("zone_a"))
            .andExpect(jsonPath("$.scenes.length()").value(19))
            .andExpect(jsonPath("$.scenes[0].key").value("room_1_scene_1"))
            .andExpect(jsonPath("$.scenes[0].group").value("rooms/room_1"))
            .andExpect(jsonPath("$.scenes[0].level").value(51.0))
            .andExpect(jsonPath("$.lights.length()").value(6))
            .andExpect(jsonPath("$.lights[0].key").value("light_1"))
            .andExpect(jsonPath("$.lights[0].rooms[0]").value("rooms/room_1"))
            .andExpect(jsonPath("$.lights[0].zones[0]").value("zones/zone_a"))
            .andExpect(jsonPath("$.lights[0].capabilities[0]").value("dimming"))
            .andExpect(jsonPath("$.rooms[0].pinned").value(false))
            .andExpect(jsonPath("$.zones[0].pinned").value(false))
            .andExpect(jsonPath("$.scenes[0].pinned").value(false))
            .andExpect(jsonPath("$.lights[0].pinned").value(false))
            .andExpect(jsonPath("$.unresolved.length()").value(0));
    }

    @Test
    @Order(3)
    void anUnresolvedEntryIsListedWithItsReasonAndNoNullFields() throws Exception {
        service.cacheChanged(Fx.changed(Fx.rename(100, "!!!")));
        mvc.perform(get("/v1/catalogue")).andExpect(status().isOk())
            .andExpect(jsonPath("$.unresolved.length()").value(1))
            .andExpect(jsonPath("$.unresolved[0].kind").value("lights"))
            .andExpect(jsonPath("$.unresolved[0].reason").value("no-key"))
            .andExpect(jsonPath("$.unresolved[0].key").doesNotExist());
    }

    @Test
    @Order(4)
    void readingTheCatalogueNeverTouchesTheBridge() throws Exception {
        mvc.perform(get("/v1/catalogue")).andExpect(status().isOk());
        mvc.perform(get("/v1/catalogue")).andExpect(status().isOk());
        verifyNoInteractions(client);
    }

    @Test
    @Order(5)
    void theCatalogueIsStillServedWhileTheBridgeIsOffline() throws Exception {
        service.online(false);
        mvc.perform(get("/v1/catalogue")).andExpect(status().isOk());
    }
}
