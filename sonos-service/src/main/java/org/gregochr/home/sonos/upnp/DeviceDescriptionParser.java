package org.gregochr.home.sonos.upnp;

import org.gregochr.home.platform.core.text.DeviceText;

/** Reads a speaker's {@code device_description.xml}: its {@code modelName} and {@code UDN}. */
public final class DeviceDescriptionParser {

    private DeviceDescriptionParser() {
    }

    /**
     * Reads a device description.
     *
     * @param xml the document
     * @return the model and the unique device name
     * @throws XmlRejectedException if the document is rejected, is not a UPnP {@code root}, or names no device
     */
    public static DeviceDescription parse(String xml) throws XmlRejectedException {
        XmlNode root = SecureXml.parse(xml);
        XmlNode device = root.child("device")
            .orElseThrow(() -> new XmlRejectedException(Rejection.UNEXPECTED_STRUCTURE));
        String udn = device.childText("UDN").map(String::strip).orElse("");
        if (udn.isEmpty()) {
            throw new XmlRejectedException(Rejection.UNEXPECTED_STRUCTURE);
        }
        String model = DeviceText.sanitize(device.childText("modelName").orElse(""), DidlParser.TEXT_LENGTH).strip();
        return new DeviceDescription(model, udn);
    }
}
