package org.gregochr.home.hue.bridge;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The fake ids the fixtures use. Every id in a fixture must be one of these, so a real id can never slip in. The
 * fake bridge ID is sixteen zeros.
 */
final class FakeIds {

    static final String BRIDGE_ID = "0000000000000000";

    static final String BRIDGE = id(1);
    static final String BRIDGE_DEVICE = id(2);
    static final String HOME = id(3);

    static final String ROOM_1 = id(10);
    static final String ZONE_A = id(11);
    static final String ZONE_B = id(12);
    static final String ZONE_C = id(13);

    static final String GROUPED_ROOM_1 = id(20);
    static final String GROUPED_ZONE_A = id(21);
    static final String GROUPED_ZONE_B = id(22);
    static final String GROUPED_ZONE_C = id(23);
    static final String GROUPED_HOME = id(24);

    /** Light 1 (dimmable only) is in the room and in zone A. */
    static final String LIGHT_1 = id(100);
    /** Light 2 has a valid colour temperature. */
    static final String LIGHT_2 = id(101);
    /** Light 3 has a colour temperature that is not valid. */
    static final String LIGHT_3 = id(102);
    /** Light 4 has a colour (xy) and a colour temperature. */
    static final String LIGHT_4 = id(103);
    /** Light 5 has a gradient. */
    static final String LIGHT_5 = id(104);
    /** Light 6 has effects. */
    static final String LIGHT_6 = id(105);

    static final String DEVICE_1 = id(200);
    static final String DEVICE_2 = id(201);
    static final String DEVICE_3 = id(202);
    static final String DEVICE_4 = id(203);
    static final String DEVICE_5 = id(204);
    static final String DEVICE_6 = id(205);

    static final String EVENT = id(400);

    /** Every fake id: the ones above, and scenes 1 to 19. */
    static final Set<String> ALL = Stream.concat(
        Stream.of(BRIDGE, BRIDGE_DEVICE, HOME, ROOM_1, ZONE_A, ZONE_B, ZONE_C, GROUPED_ROOM_1, GROUPED_ZONE_A,
            GROUPED_ZONE_B, GROUPED_ZONE_C, GROUPED_HOME, LIGHT_1, LIGHT_2, LIGHT_3, LIGHT_4, LIGHT_5, LIGHT_6,
            DEVICE_1, DEVICE_2, DEVICE_3, DEVICE_4, DEVICE_5, DEVICE_6, EVENT),
        scenes().stream()).collect(java.util.stream.Collectors.toUnmodifiableSet());

    private FakeIds() {
    }

    static String scene(int number) {
        return id(300 + number);
    }

    static List<String> scenes() {
        return java.util.stream.IntStream.rangeClosed(1, 19).mapToObj(FakeIds::scene).toList();
    }

    private static String id(int number) {
        return String.format("00000000-0000-4000-8000-%012d", number);
    }
}
