package org.gregochr.home.sonos.upnp;

/** A UPnP service on a speaker, with the path its control requests go to. */
public enum Service {

    /** Transport: play, pause, the URI that is loaded. */
    AV_TRANSPORT("AVTransport", "/MediaRenderer/AVTransport/Control"),

    /** Volume and mute. */
    RENDERING_CONTROL("RenderingControl", "/MediaRenderer/RenderingControl/Control"),

    /** The household's zone groups. */
    ZONE_GROUP_TOPOLOGY("ZoneGroupTopology", "/ZoneGroupTopology/Control"),

    /** Favourites and the other containers. */
    CONTENT_DIRECTORY("ContentDirectory", "/MediaServer/ContentDirectory/Control"),

    /** The household id and other device properties. */
    DEVICE_PROPERTIES("DeviceProperties", "/DeviceProperties/Control");

    private final String serviceName;
    private final String controlPath;

    Service(String serviceName, String controlPath) {
        this.serviceName = serviceName;
        this.controlPath = controlPath;
    }

    /**
     * The service type URN, as the envelope and the {@code SOAPACTION} header name it.
     *
     * @return for example {@code urn:schemas-upnp-org:service:AVTransport:1}
     */
    public String urn() {
        return "urn:schemas-upnp-org:service:" + serviceName + ":1";
    }

    /**
     * The path control requests are posted to.
     *
     * @return the path, starting with a slash
     */
    public String controlPath() {
        return controlPath;
    }
}
