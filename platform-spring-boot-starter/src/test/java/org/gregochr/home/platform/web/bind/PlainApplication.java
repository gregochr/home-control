package org.gregochr.home.platform.web.bind;

import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;

/** An app with the starter's auto-configurations on its classpath and nothing that asks for the loopback checks. */
@SpringBootConfiguration(proxyBeanMethods = false)
@EnableAutoConfiguration
class PlainApplication {
}
