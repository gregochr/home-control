package org.gregochr.home.platform.web.endpoint;

import org.gregochr.home.platform.core.testing.LoopbackBinding;
import org.gregochr.home.platform.web.fixture.LampTestApplication;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** A starter test server on a random port listens on loopback, by the test {@code application.properties}. */
@Tag("spring")
@SpringBootTest(classes = LampTestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LoopbackBindingTest {

    @LocalServerPort
    private int port;

    @Test
    void theServerListensOnLoopbackOnly() {
        LoopbackBinding.assertServerIsBoundToLoopback(port);
    }
}
