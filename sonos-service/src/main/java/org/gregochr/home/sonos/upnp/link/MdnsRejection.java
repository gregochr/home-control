package org.gregochr.home.sonos.upnp.link;

/** Why an mDNS packet was dropped: a name for a count, never any part of the packet. */
enum MdnsRejection {
    /** Not a well-formed DNS response: a bad header, name, record or length, or a duplicated TXT key. */
    MALFORMED,
    /** The truncation bit is set; a split response is not reassembled. */
    TRUNCATED,
    /** More than one {@code _sonos._tcp} instance in one packet. */
    MULTIPLE,
    /** A Sonos packet with no usable instance, or an instance whose TXT record is not in the same packet. */
    INCOMPLETE,
    /** The source address is outside the interface's IPv4 network. */
    OFF_LINK,
    /** {@code location} absent or empty. */
    LOCATION_MISSING,
    /** {@code location} does not start with exactly {@code http://}. */
    LOCATION_SCHEME,
    /** The {@code location} host is not a dotted-quad IPv4 literal. */
    LOCATION_HOST,
    /** The {@code location} has no {@code :port}, or the port is not 1 to 5 digits. */
    LOCATION_PORT_FORM,
    /** The {@code location} path is not exactly {@code /xml/device_description.xml}. */
    LOCATION_PATH,
    /** {@code location} names a host other than the packet's source. */
    SOURCE,
    /** The {@code location} port is above 65535. */
    PORT,
    /** The address policy refused the address or the port. */
    ENDPOINT,
    /** {@code hhid} missing or malformed. */
    HOUSEHOLD,
    /** {@code uuid} missing, not a RINCON player, or not the id the instance name starts with. */
    ID,
    /** The packet made the reader throw. */
    UNREADABLE
}
