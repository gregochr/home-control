package org.gregochr.home.sonos.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The Sonos service: the household's rooms behind the platform's REST and event API. It lives in {@code config} so
 * that, with {@code api}, it is the only code that touches Spring.
 */
@SpringBootApplication(scanBasePackages = "org.gregochr.home.sonos")
public class SonosServiceApplication {

    /**
     * Starts the service.
     *
     * @param args the command line
     */
    public static void main(String[] args) {
        SpringApplication.run(SonosServiceApplication.class, args);
    }
}
