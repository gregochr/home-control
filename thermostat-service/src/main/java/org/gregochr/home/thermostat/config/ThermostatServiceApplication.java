package org.gregochr.home.thermostat.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** The thermostat service: a simulated thermostat's zones behind the platform's REST and event API. */
@SpringBootApplication(scanBasePackages = "org.gregochr.home.thermostat")
public class ThermostatServiceApplication {

    /**
     * Starts the service.
     *
     * @param args the command line
     */
    public static void main(String[] args) {
        SpringApplication.run(ThermostatServiceApplication.class, args);
    }
}
