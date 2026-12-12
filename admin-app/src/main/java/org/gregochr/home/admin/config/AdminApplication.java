package org.gregochr.home.admin.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The admin app: a read-only web client of the device services (ADR-0029). It lives in {@code config} so that, with
 * {@code api}, it is the only code that touches Spring.
 */
@SpringBootApplication(scanBasePackages = "org.gregochr.home.admin")
public class AdminApplication {

    /**
     * Starts the app.
     *
     * @param args the command line
     */
    public static void main(String[] args) {
        SpringApplication.run(AdminApplication.class, args);
    }
}
