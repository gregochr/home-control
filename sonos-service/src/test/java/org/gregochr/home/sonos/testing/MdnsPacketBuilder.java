package org.gregochr.home.sonos.testing;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Builds mDNS packets for tests, byte by byte, so a test can break exactly one rule. Sections are appended in order
 * (questions, answers, authority, additional), and {@link #position()} is the offset the next byte lands at, which is
 * what a compression pointer names. Every id, name and address is one of the fakes the public-file scan allows.
 */
public final class MdnsPacketBuilder {

    public static final int TYPE_A = 1;
    public static final int TYPE_PTR = 12;
    public static final int TYPE_TXT = 16;
    public static final int TYPE_AAAA = 28;
    public static final int TYPE_SRV = 33;
    public static final int TYPE_NSEC = 47;
    public static final int CLASS_IN = 1;
    public static final int CACHE_FLUSH = 0x8000;
    public static final long TTL = 120;
    public static final int HEADER = 12;
    /** Where the {@code local} label starts inside {@link #service()}: after {@code _sonos} and {@code _tcp}. */
    public static final int LOCAL_LABEL = 12;

    /** A response with the authoritative bit, which is what a speaker sends. */
    public static final int RESPONSE = 0x8400;

    public static final String ROOM = "Living Room";
    public static final String LOCATION = "http://192.0.2.10:1400/xml/device_description.xml";

    private final ByteArrayOutputStream body = new ByteArrayOutputStream();
    private int flags = RESPONSE;
    private int questions;
    private int answers;
    private int authority;
    private int additional;

    private MdnsPacketBuilder() {
    }

    /** An empty response: no questions and no records. */
    public static MdnsPacketBuilder response() {
        return new MdnsPacketBuilder();
    }

    /** A response with a given flags word (QR, opcode, AA, TC, RCODE). */
    public static MdnsPacketBuilder withFlags(int flags) {
        MdnsPacketBuilder builder = new MdnsPacketBuilder();
        builder.flags = flags;
        return builder;
    }

    /** One label as bytes: its length, then its text. */
    public static byte[] label(String text) {
        byte[] bytes = text.getBytes(StandardCharsets.ISO_8859_1);
        return cat(new byte[] {(byte) bytes.length}, bytes);
    }

    /** A name written out in full: each label, then the root. */
    public static byte[] name(String... labels) {
        byte[] name = new byte[0];
        for (String label : labels) {
            name = cat(name, label(label));
        }
        return cat(name, new byte[] {0});
    }

    /** A compression pointer to an offset in the packet. */
    public static byte[] pointer(int offset) {
        return new byte[] {(byte) (0xC0 | offset >> 8), (byte) offset};
    }

    /** The service name {@code _sonos._tcp.local}. */
    public static byte[] service() {
        return name("_sonos", "_tcp", "local");
    }

    /** The instance name {@code <player>@<room>._sonos._tcp.local}. */
    public static byte[] instance(String player, String room) {
        return name(player + "@" + room, "_sonos", "_tcp", "local");
    }

    /** The instance label alone, then a pointer: how a compressed name spells an instance. */
    public static byte[] instanceBefore(String player, String room, int serviceOffset) {
        return cat(label(player + "@" + room), pointer(serviceOffset));
    }

    /** The bytes joined. */
    public static byte[] cat(byte[]... parts) {
        ByteArrayOutputStream joined = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            joined.writeBytes(part);
        }
        return joined.toByteArray();
    }

    /** TXT data: each string behind its length byte. */
    public static byte[] txt(String... strings) {
        byte[] data = new byte[0];
        for (String text : strings) {
            data = cat(data, label(text));
        }
        return data;
    }

    /** TXT data from strings given as bytes, for keys and values that are not ISO-8859-1 text. */
    public static byte[] txtBytes(byte[]... strings) {
        byte[] data = new byte[0];
        for (byte[] text : strings) {
            data = cat(data, new byte[] {(byte) text.length}, text);
        }
        return data;
    }

    /** SRV data: priority 0, weight 0, a port, and a target name. */
    public static byte[] srv(int port, byte[] target) {
        return cat(new byte[] {0, 0, 0, 0, (byte) (port >> 8), (byte) port}, target);
    }

    /** A host address as four bytes. */
    public static byte[] address(int first, int second, int third, int fourth) {
        return new byte[] {(byte) first, (byte) second, (byte) third, (byte) fourth};
    }

    /** Where the next byte of the body lands in the packet. */
    public int position() {
        return HEADER + body.size();
    }

    /** Adds a question. */
    public MdnsPacketBuilder question(byte[] name, int type, int recordClass) {
        body.writeBytes(name);
        body.writeBytes(new byte[] {(byte) (type >> 8), (byte) type, (byte) (recordClass >> 8), (byte) recordClass});
        questions++;
        return this;
    }

    /** Adds an answer record. */
    public MdnsPacketBuilder answer(byte[] owner, int type, int recordClass, long ttl, byte[] data) {
        record(owner, type, recordClass, ttl, data);
        answers++;
        return this;
    }

    /** Adds an authority record. */
    public MdnsPacketBuilder authority(byte[] owner, int type, int recordClass, long ttl, byte[] data) {
        record(owner, type, recordClass, ttl, data);
        authority++;
        return this;
    }

    /** Adds an additional record. */
    public MdnsPacketBuilder additional(byte[] owner, int type, int recordClass, long ttl, byte[] data) {
        record(owner, type, recordClass, ttl, data);
        additional++;
        return this;
    }

    /** Adds bytes that are not a record, and not counted as one. */
    public MdnsPacketBuilder raw(byte[] bytes) {
        body.writeBytes(bytes);
        return this;
    }

    /** Adds a record whose length field says something other than what follows it. */
    public MdnsPacketBuilder additionalWithLength(byte[] owner, int type, int declaredLength, byte[] data) {
        body.writeBytes(owner);
        body.writeBytes(new byte[] {(byte) (type >> 8), (byte) type, (byte) (CLASS_IN >> 8), (byte) CLASS_IN, 0, 0,
            0, (byte) TTL, (byte) (declaredLength >> 8), (byte) declaredLength});
        body.writeBytes(data);
        additional++;
        return this;
    }

    private void record(byte[] owner, int type, int recordClass, long ttl, byte[] data) {
        body.writeBytes(owner);
        body.writeBytes(new byte[] {(byte) (type >> 8), (byte) type, (byte) (recordClass >> 8), (byte) recordClass,
            (byte) (ttl >> 24), (byte) (ttl >> 16), (byte) (ttl >> 8), (byte) ttl, (byte) (data.length >> 8),
            (byte) data.length});
        body.writeBytes(data);
    }

    /** The finished packet, with the counts of what was added. */
    public byte[] build() {
        byte[] header = {0, 0, (byte) (flags >> 8), (byte) flags, (byte) (questions >> 8), (byte) questions,
            (byte) (answers >> 8), (byte) answers, (byte) (authority >> 8), (byte) authority,
            (byte) (additional >> 8), (byte) additional};
        return cat(header, body.toByteArray());
    }

    /** The finished packet with the three counts written as given, whatever was added. */
    public byte[] buildWithCounts(int questionCount, int answerCount, int authorityCount, int additionalCount) {
        byte[] packet = build();
        int[] counts = {questionCount, answerCount, authorityCount, additionalCount};
        for (int i = 0; i < counts.length; i++) {
            packet[4 + 2 * i] = (byte) (counts[i] >> 8);
            packet[5 + 2 * i] = (byte) counts[i];
        }
        return packet;
    }

    /** The TXT strings a speaker sends, with the three that matter and two that do not. */
    public static String[] speakerTxt(String player, String household, String location) {
        return new String[] {"location=" + location, "hhid=" + household, "uuid=" + player, "bootseq=1",
            "protovers=1.24"};
    }

    /**
     * What a speaker sends: a PTR answer for the service, then the instance's TXT, SRV, and the host's A, AAAA and
     * NSEC records in the additional section, every name written out in full.
     */
    public static byte[] speaker(String player, String household, String location) {
        byte[] instance = instance(player, ROOM);
        byte[] host = name("Sonos-FAKEHOST", "local");
        return response()
            .answer(service(), TYPE_PTR, CLASS_IN, TTL, instance)
            .additional(instance, TYPE_TXT, CLASS_IN | CACHE_FLUSH, TTL, txt(speakerTxt(player, household, location)))
            .additional(instance, TYPE_SRV, CLASS_IN | CACHE_FLUSH, TTL, srv(1400, host))
            .additional(host, TYPE_A, CLASS_IN | CACHE_FLUSH, TTL, address(192, 0, 2, 10))
            .additional(host, TYPE_AAAA, CLASS_IN | CACHE_FLUSH, TTL, new byte[16])
            .additional(instance, TYPE_NSEC, CLASS_IN | CACHE_FLUSH, TTL, cat(instance, new byte[] {0, 1, 0x40}))
            .build();
    }

    /** The speaker of {@link #speaker} with the fixed fakes. */
    public static byte[] speaker() {
        return speaker(FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, LOCATION);
    }

    /** The same packet with every name after the first written as a pointer back to the first mention. */
    public static byte[] compressedSpeaker(String player, String household, String location) {
        MdnsPacketBuilder builder = response();
        int service = builder.position();
        builder.answer(service(), TYPE_PTR, CLASS_IN, TTL, instanceBefore(player, ROOM, service));
        byte[] instance = instanceBefore(player, ROOM, service);
        byte[] host = cat(label("Sonos-FAKEHOST"), pointer(service + LOCAL_LABEL));
        return builder
            .additional(instance, TYPE_TXT, CLASS_IN | CACHE_FLUSH, TTL, txt(speakerTxt(player, household, location)))
            .additional(instance, TYPE_SRV, CLASS_IN | CACHE_FLUSH, TTL, srv(1400, host))
            .additional(host, TYPE_A, CLASS_IN | CACHE_FLUSH, TTL, address(192, 0, 2, 10))
            .build();
    }

    /** A copy of a packet with one byte changed. */
    public static byte[] with(byte[] packet, int index, int value) {
        byte[] copy = Arrays.copyOf(packet, packet.length);
        copy[index] = (byte) value;
        return copy;
    }
}
