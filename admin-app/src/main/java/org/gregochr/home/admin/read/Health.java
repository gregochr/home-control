package org.gregochr.home.admin.read;

/**
 * What a service's {@code /actuator/health} said, status only.
 *
 * @param status the status text, such as {@code UP}; empty when the body had none
 */
public record Health(String status) {

    /**
     * Says whether the service reports itself up.
     *
     * @return true for {@code UP}
     */
    public boolean up() {
        return "UP".equals(status);
    }
}
