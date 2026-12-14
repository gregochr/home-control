package org.gregochr.home.sonos.upnp.link;

import java.util.List;

/**
 * A domain name read from an mDNS packet, as its labels. A label is kept as the text of its bytes (one character per
 * byte), because a label may hold dots, spaces and non-ASCII bytes, and a name is never split or joined as dotted
 * text. Labels are compared as raw bytes with ASCII case folding only.
 *
 * @param labels the labels, first to last, without the root
 * @param end where the name's own bytes end in the packet: after its root label or after its first pointer
 */
record DnsName(List<String> labels, int end) {

    private static final List<String> SERVICE = List.of("_sonos", "_tcp", "local");
    private static final int INSTANCE_LABELS = SERVICE.size() + 1;

    /**
     * Copies the labels.
     *
     * @throws NullPointerException if the labels are null
     */
    DnsName {
        labels = List.copyOf(labels);
    }

    /**
     * Tells whether this is exactly the service name {@code _sonos._tcp.local}.
     *
     * @return true if it is
     */
    boolean isService() {
        return sameLabels(labels, SERVICE);
    }

    /**
     * Tells whether this is {@code <instance>._sonos._tcp.local}: one label, then the service name.
     *
     * @return true if it is
     */
    boolean isInstance() {
        return labels.size() == INSTANCE_LABELS && sameLabels(labels.subList(1, INSTANCE_LABELS), SERVICE);
    }

    /**
     * The first label, which for an instance name is the instance's own name.
     *
     * @return the label
     */
    String first() {
        return labels.get(0);
    }

    /**
     * A key under which two names that are equal (ignoring ASCII case) are the same.
     *
     * @return the key
     */
    String key() {
        StringBuilder key = new StringBuilder();
        for (String label : labels) {
            key.append((char) label.length()).append(asciiLower(label));
        }
        return key.toString();
    }

    /**
     * Lower-cases the ASCII letters of a text and nothing else. {@code String.toLowerCase} and
     * {@code equalsIgnoreCase} fold more than that (the dotless i and the Kelvin sign fold to ASCII letters), which a
     * byte comparison must not.
     *
     * @param text the text
     * @return the text with only A to Z lowered
     */
    static String asciiLower(String text) {
        char[] chars = text.toCharArray();
        for (int i = 0; i < chars.length; i++) {
            if (chars[i] >= 'A' && chars[i] <= 'Z') {
                chars[i] += 'a' - 'A';
            }
        }
        return new String(chars);
    }

    private static boolean sameLabels(List<String> actual, List<String> expected) {
        if (actual.size() != expected.size()) {
            return false;
        }
        for (int i = 0; i < expected.size(); i++) {
            if (!asciiLower(actual.get(i)).equals(expected.get(i))) {
                return false;
            }
        }
        return true;
    }

    @Override
    public String toString() {
        return "DnsName[labels=" + labels.size() + "]";
    }
}
