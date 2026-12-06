package org.gregochr.home.platform.web.lifecycle;

import org.gregochr.home.platform.web.fixture.LampBeans;
import org.gregochr.home.platform.web.fixture.LampController;
import org.gregochr.home.platform.web.fixture.RecordingHalter;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Import;

/**
 * The lamp service for tests that start their own application with a real scheduler. It names its parts instead
 * of scanning, so the fixture's manual-time configuration is not picked up.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@Import({LampBeans.class, LampController.class, RecordingHalter.class})
class ShutdownApplication {
}
