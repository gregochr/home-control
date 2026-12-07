package org.gregochr.home.sonos.upnp;

/**
 * What a speaker says about itself in its device description. The UDN is the player's own id, so
 * {@link #toString()} does not show it.
 *
 * @param modelName the model, such as the catalogue shows it; cleaned of control characters
 * @param udn the unique device name, {@code uuid:RINCON_...}
 */
public record DeviceDescription(String modelName, String udn) {

    @Override
    public String toString() {
        return "DeviceDescription[modelName=" + modelName + "]";
    }
}
