package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.Random;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.MdnsPacketBuilder;
import org.junit.jupiter.api.Test;

/**
 * The reader against the parser directly, not through the search's catch-all: whatever bytes arrive, every packet ends
 * in a claim or a rejection and never in another exception. The seed is fixed, so a failure is the same every run.
 */
class MdnsMessagesFuzzTest {

    private static final long SEED = 0x5EED_4D44_4E53L;
    private static final int PACKETS = 10_000;

    private static void mustEndInAnOutcome(byte[] packet, Map<MdnsRejection, Integer> counts) {
        MdnsMessages.Outcome outcome = MdnsMessages.parse(packet);
        assertThat(outcome).isNotNull();
        if (outcome instanceof MdnsMessages.Outcome.Rejected rejected) {
            counts.merge(rejected.reason(), 1, Integer::sum);
        }
        MdnsMessages.worthParsing(packet);
    }

    @Test
    void tenThousandRandomPacketsEachEndInAClaimOrARejection() {
        Random random = new Random(SEED);
        Map<MdnsRejection, Integer> counts = new EnumMap<>(MdnsRejection.class);
        for (int i = 0; i < PACKETS; i++) {
            byte[] packet = new byte[random.nextInt(200)];
            random.nextBytes(packet);
            if (packet.length > 2 && random.nextBoolean()) {
                packet[2] = (byte) 0x84;
            }
            mustEndInAnOutcome(packet, counts);
        }
        assertThat(counts).containsKey(MdnsRejection.MALFORMED);
    }

    @Test
    void tenThousandMutationsOfAValidPacketEachEndInAClaimOrARejection() {
        Random random = new Random(SEED + 1);
        byte[][] valid = {MdnsPacketBuilder.speaker(),
            MdnsPacketBuilder.compressedSpeaker(FakeIds.PLAYER_2, FakeIds.HOUSEHOLD_2, MdnsPacketBuilder.LOCATION)};
        Map<MdnsRejection, Integer> counts = new EnumMap<>(MdnsRejection.class);
        for (int i = 0; i < PACKETS; i++) {
            byte[] packet = valid[random.nextInt(valid.length)];
            int changes = 1 + random.nextInt(4);
            for (int change = 0; change < changes; change++) {
                packet = mutate(packet, random);
            }
            mustEndInAnOutcome(packet, counts);
        }
        assertThat(counts).containsKeys(MdnsRejection.MALFORMED, MdnsRejection.INCOMPLETE);
    }

    private static byte[] mutate(byte[] packet, Random random) {
        byte[] copy = Arrays.copyOf(packet, packet.length);
        if (copy.length == 0) {
            return copy;
        }
        switch (random.nextInt(4)) {
            case 0 -> copy[random.nextInt(copy.length)] = (byte) random.nextInt(256);
            case 1 -> copy[random.nextInt(copy.length)] ^= (byte) (1 << random.nextInt(8));
            case 2 -> copy = Arrays.copyOf(copy, random.nextInt(copy.length + 1));
            default -> {
                int at = random.nextInt(copy.length);
                copy = MdnsPacketBuilder.cat(Arrays.copyOf(copy, at), new byte[] {(byte) random.nextInt(256)},
                    Arrays.copyOfRange(copy, at, copy.length));
            }
        }
        return copy;
    }

    @Test
    void aSeedOfEveryPrefixOfAValidPacketEndsInAnOutcome() {
        byte[] valid = MdnsPacketBuilder.speaker();
        Map<MdnsRejection, Integer> counts = new EnumMap<>(MdnsRejection.class);
        for (int length = 0; length <= valid.length; length++) {
            mustEndInAnOutcome(Arrays.copyOf(valid, length), counts);
        }
        assertThat(counts.get(MdnsRejection.MALFORMED)).isGreaterThan(100);
    }
}
