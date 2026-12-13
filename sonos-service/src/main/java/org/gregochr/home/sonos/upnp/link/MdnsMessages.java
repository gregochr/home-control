package org.gregochr.home.sonos.upnp.link;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads one mDNS packet for what a Sonos speaker announces (ADR-0031): the instance named by a {@code PTR} record for
 * {@code _sonos._tcp.local}, and the {@code location}, {@code hhid} and {@code uuid} keys of that instance's
 * {@code TXT} record in the same packet. It is hand-written for exactly that and never builds or sends a packet.
 *
 * <p>It is stricter than the RFC: a truncated (TC) packet is refused rather than reassembled, a packet is refused if
 * any TXT record of a Sonos instance repeats one of the three keys, and a packet with more than one instance is
 * refused. Counts are unsigned and bounded before use (at most {@value #MAX_RECORDS} entries in all, questions
 * and records together, in 12 to {@value #MAX_PACKET} bytes), no count drives an allocation (a question's name is
 * checked, not built), every read is bounds-checked, and nothing a packet
 * held is ever put into a rejection, an exception or a {@code toString}. A record with a time to live of 0 (a
 * goodbye) is ignored.
 */
final class MdnsMessages {

    /**
     * What a Sonos packet announced. It is only a claim anyone on the LAN can send.
     *
     * @param instance the instance label, {@code <player id>@<room name>}
     * @param location the {@code location} TXT value
     * @param household the {@code hhid} TXT value
     * @param uuid the {@code uuid} TXT value
     */
    record Service(String instance, String location, String household, String uuid) {

        @Override
        public String toString() {
            return "Service[]";
        }
    }

    /** What reading a packet gave: the claim, or the one reason it was refused. */
    sealed interface Outcome {

        /**
         * A packet that announced one instance completely.
         *
         * @param service the claim
         */
        record Parsed(Service service) implements Outcome {

            @Override
            public String toString() {
                return "Parsed[]";
            }
        }

        /**
         * A packet that was refused.
         *
         * @param reason the first rule it broke
         */
        record Rejected(MdnsRejection reason) implements Outcome {
        }
    }

    /** The largest packet read: mDNS responses are at most 9,000 bytes (RFC 6762 section 17). */
    static final int MAX_PACKET = 9_000;
    private static final int MAX_RECORDS = 64;
    private static final int FLAGS = 2;
    private static final int QUESTIONS = 4;
    private static final int ANSWERS = 6;
    private static final int AUTHORITY = 8;
    private static final int ADDITIONAL = 10;
    private static final int RESPONSE_BIT = 0x8000;
    private static final int OPCODE_AND_RCODE = 0x780F;
    private static final int TRUNCATED_BIT = 0x0200;
    private static final int CLASS_MASK = 0x7FFF;
    private static final int CLASS_IN = 1;
    private static final int QUESTION_TAIL = 4;
    private static final int RECORD_CLASS = 2;
    private static final int RECORD_TTL = 4;
    private static final int RECORD_LENGTH = 8;
    private static final int RECORD_DATA = 10;
    private static final int TYPE_A = 1;
    private static final int TYPE_PTR = 12;
    private static final int TYPE_TXT = 16;
    private static final int TYPE_SRV = 33;
    private static final int A_LENGTH = 4;
    private static final int SRV_FIXED = 6;
    private static final int RESPONSE_FLAG = 0x80;
    private static final int FLAGS_HIGH_BYTE = 2;
    private static final byte[] SONOS_LABEL = {6, '_', 's', 'o', 'n', 'o', 's'};
    private static final Set<String> KEYS = Set.of("location", "hhid", "uuid");

    private MdnsMessages() {
    }

    /**
     * A cheap test, made before anything is parsed, of whether a packet is worth parsing: it is long enough for a
     * header, it is a response (QR 1), and the label {@code _sonos} (its length byte, then its bytes, ASCII case
     * folded) occurs anywhere after the header. A packet that names the service at all holds that label uncompressed
     * at its first mention, because a pointer can only point backwards. A false match only costs a parse.
     *
     * @param data the packet
     * @return true if the packet should be parsed
     */
    static boolean worthParsing(byte[] data) {
        if (data.length < DnsReader.HEADER || (data[FLAGS_HIGH_BYTE] & RESPONSE_FLAG) == 0) {
            return false;
        }
        for (int start = DnsReader.HEADER; start + SONOS_LABEL.length <= data.length; start++) {
            if (labelAt(data, start)) {
                return true;
            }
        }
        return false;
    }

    private static boolean labelAt(byte[] data, int start) {
        for (int i = 0; i < SONOS_LABEL.length; i++) {
            if (fold(data[start + i]) != SONOS_LABEL[i]) {
                return false;
            }
        }
        return true;
    }

    private static int fold(byte value) {
        return value >= 'A' && value <= 'Z' ? value + ('a' - 'A') : value;
    }

    /**
     * Reads a packet.
     *
     * @param data the packet
     * @return what it announced, or the first rule it broke
     */
    static Outcome parse(byte[] data) {
        try {
            return new Outcome.Parsed(read(new DnsReader(data)));
        } catch (PacketException e) {
            return new Outcome.Rejected(e.reason());
        }
    }

    private static Service read(DnsReader in) {
        DnsReader.require(in.length() >= DnsReader.HEADER && in.length() <= MAX_PACKET);
        int flags = in.u16(FLAGS);
        DnsReader.require((flags & RESPONSE_BIT) != 0 && (flags & OPCODE_AND_RCODE) == 0);
        if ((flags & TRUNCATED_BIT) != 0) {
            throw new PacketException(MdnsRejection.TRUNCATED);
        }
        int questions = in.u16(QUESTIONS);
        int records = in.u16(ANSWERS) + in.u16(AUTHORITY) + in.u16(ADDITIONAL);
        DnsReader.require(questions + records <= MAX_RECORDS);
        int position = skipQuestions(in, questions);
        Collected collected = new Collected();
        for (int i = 0; i < records; i++) {
            position = readRecord(in, position, collected);
        }
        return collected.service();
    }

    private static int skipQuestions(DnsReader in, int questions) {
        int position = DnsReader.HEADER;
        for (int i = 0; i < questions; i++) {
            position = in.skipName(position, in.length()) + QUESTION_TAIL;
            DnsReader.require(position <= in.length());
        }
        return position;
    }

    /** Reads one record at a position and returns where the next one starts. */
    private static int readRecord(DnsReader in, int position, Collected collected) {
        DnsName owner = in.name(position, in.length());
        int fixed = owner.end();
        int type = in.u16(fixed);
        int recordClass = in.u16(fixed + RECORD_CLASS) & CLASS_MASK;
        long ttl = in.u32(fixed + RECORD_TTL);
        int start = fixed + RECORD_DATA;
        int end = start + in.u16(fixed + RECORD_LENGTH);
        DnsReader.require(end <= in.length());
        if (type == TYPE_PTR || type == TYPE_TXT || type == TYPE_SRV || type == TYPE_A) {
            DnsReader.require(recordClass == CLASS_IN);
            readData(in, type, owner, start, end, collected, ttl > 0);
        }
        return end;
    }

    private static void readData(DnsReader in, int type, DnsName owner, int start, int end, Collected collected,
                                 boolean live) {
        switch (type) {
            case TYPE_PTR -> {
                DnsName target = in.name(start, end);
                if (live && owner.isService() && target.isInstance()) {
                    collected.instance(target);
                }
            }
            case TYPE_TXT -> {
                if (live && owner.isInstance()) {
                    collected.text(owner, in, start, end);
                }
            }
            case TYPE_SRV -> {
                DnsReader.require(end - start >= SRV_FIXED + 1);
                in.name(start + SRV_FIXED, end);
            }
            default -> DnsReader.require(end - start == A_LENGTH);
        }
    }

    /** What the records of one packet said, kept only until the packet has been read. */
    private static final class Collected {

        private final Map<String, DnsName> instances = new HashMap<>();
        private final Map<String, Map<String, String>> texts = new HashMap<>();

        void instance(DnsName name) {
            instances.putIfAbsent(name.key(), name);
        }

        /** Reads the strings of a TXT record of an instance; a repeated key, in any record of it, is an error. */
        void text(DnsName owner, DnsReader in, int start, int end) {
            Map<String, String> values = texts.computeIfAbsent(owner.key(), key -> new HashMap<>());
            int position = start;
            while (position < end) {
                int length = in.u8(position);
                position++;
                DnsReader.require(position + length <= end);
                keep(values, in.text(position, length));
                position += length;
            }
        }

        private static void keep(Map<String, String> values, String entry) {
            int equals = entry.indexOf('=');
            String key = DnsName.asciiLower(equals < 0 ? entry : entry.substring(0, equals));
            if (KEYS.contains(key)) {
                DnsReader.require(values.put(key, equals < 0 ? "" : entry.substring(equals + 1)) == null);
            }
        }

        Service service() {
            if (instances.size() > 1) {
                throw new PacketException(MdnsRejection.MULTIPLE);
            }
            List<DnsName> only = new ArrayList<>(instances.values());
            Map<String, String> values = only.isEmpty() ? null : texts.get(only.get(0).key());
            if (values == null) {
                throw new PacketException(MdnsRejection.INCOMPLETE);
            }
            return new Service(only.get(0).first(), required(values, "location", MdnsRejection.LOCATION_MISSING),
                required(values, "hhid", MdnsRejection.HOUSEHOLD), required(values, "uuid", MdnsRejection.ID));
        }

        private static String required(Map<String, String> values, String key, MdnsRejection missing) {
            String value = values.get(key);
            if (value == null) {
                throw new PacketException(missing);
            }
            return value;
        }
    }
}
