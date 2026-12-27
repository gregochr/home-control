package org.gregochr.home.music.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The music service: the owner's list of things to play (docs/STEP-12B.md). It lives in {@code config} so that, with
 * {@code api}, it is the only code that touches Spring.
 */
@SpringBootApplication(scanBasePackages = "org.gregochr.home.music")
public class MusicServiceApplication {

    /**
     * Starts the service.
     *
     * @param args the command line
     */
    public static void main(String[] args) {
        SpringApplication.run(MusicServiceApplication.class, args);
    }
}
