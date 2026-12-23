package org.gregochr.home.sonos.config;

import java.security.Security;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The Sonos service: the household's rooms behind the platform's REST and event API. It lives in {@code config} so
 * that, with {@code api}, it is the only code that touches Spring.
 */
@SpringBootApplication(scanBasePackages = "org.gregochr.home.sonos")
public class SonosServiceApplication {

    /** The JDK's setting for how long a failed name lookup is remembered, in seconds. */
    static final String NEGATIVE_DNS_TTL = "networkaddress.cache.negative.ttl";

    static {
        // The relay retries a station's name after a failed lookup within seconds, so a failure is not cached longer.
        Security.setProperty(NEGATIVE_DNS_TTL, "1");
    }

    /**
     * Starts the service.
     *
     * @param args the command line
     */
    public static void main(String[] args) {
        SpringApplication.run(SonosServiceApplication.class, args);
    }
}
