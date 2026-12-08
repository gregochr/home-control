package org.gregochr.home.deck.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The deck adapter: a client of the Hue and Sonos services that keeps Companion's custom variables in step with
 * them. It lives in {@code config} so that, with {@code api}, it is the only code that touches Spring.
 */
@SpringBootApplication(scanBasePackages = "org.gregochr.home.deck")
public class DeckAdapterApplication {

    /**
     * Starts the adapter.
     *
     * @param args the command line
     */
    public static void main(String[] args) {
        SpringApplication.run(DeckAdapterApplication.class, args);
    }
}
