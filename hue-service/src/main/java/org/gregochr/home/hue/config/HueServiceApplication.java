package org.gregochr.home.hue.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The hue service: the Philips Hue bridge's rooms, zones and scenes behind the platform's REST and event API.
 * It lives in {@code config} so that, with {@code api}, it is the only code that touches Spring.
 */
@SpringBootApplication(scanBasePackages = "org.gregochr.home.hue")
public class HueServiceApplication {

    /**
     * Starts the service.
     *
     * @param args the command line
     */
    public static void main(String[] args) {
        SpringApplication.run(HueServiceApplication.class, args);
    }
}
