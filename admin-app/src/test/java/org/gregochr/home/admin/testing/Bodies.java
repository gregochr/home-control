package org.gregochr.home.admin.testing;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Placeholder response bodies of the two services, in the shapes docs/API.md gives, and a way to parse them. */
public final class Bodies {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    /** sonos-service's state: a playing leader with a volume change coming, a muted member, a sleeper, a gone room. */
    public static final String SONOS_STATE = """
        {"service":"sonos","resources":{
          "household/home":{"reported":{"online":true},"desired":null,"pendingCommandId":null},
          "rooms/lounge":{"reported":{"id":"0123456789abcdef","online":true,"apiDisabled":false,
            "coordinator":"lounge","members":["bed1","lounge"],"playback":"PLAYING","volume":18,"muted":false,
            "fixedVolume":false,"track":{"title":"Example Song","artist":"Example Artist","album":"Example Album"},
            "source":"radio","favourite":"radio_one","streamTitle":null},
            "desired":{"volume":{"volume":22}},"pendingCommandId":"00000000-0000-4000-8000-000000000001"},
          "rooms/bed1":{"reported":{"id":"fedcba9876543210","online":true,"apiDisabled":false,
            "coordinator":"lounge","members":["bed1","lounge"],"playback":"PLAYING","volume":10,"muted":true,
            "fixedVolume":false,"track":{"title":"Example Song","artist":"Example Artist","album":null},
            "source":"radio","favourite":"radio_one"},"desired":null,"pendingCommandId":null},
          "rooms/guest_room":{"reported":{"id":"00112233445566ff","online":false,"apiDisabled":false,
            "coordinator":null,"members":[],"playback":null,"volume":null,"track":null},
            "desired":null,"pendingCommandId":null},
          "rooms/study":{"reported":{"id":"ffeeddccbbaa9988","online":false,"gone":true},"desired":null,
            "pendingCommandId":null}
        }}
        """;

    /** sonos-service's catalogue, names and keys. */
    public static final String SONOS_CATALOGUE = """
        {"rooms":[{"key":"lounge","id":"0123456789abcdef","name":"Lounge","model":"Example Model",
            "coordinator":"lounge","volumeCap":60,"pinned":false},
          {"key":"bed1","id":"fedcba9876543210","name":"Bedroom","coordinator":"lounge","pinned":true}],
         "favourites":[{"key":"radio_one","id":"fedcba9876543210","name":"Radio One","type":"radio","playable":true,
            "pinned":true}],
         "households":[{"id":"00112233445566ff","players":3,"chosen":true}],"unresolved":[]}
        """;

    /** hue-service's state: a room that is on with a brightness change coming, an off zone, a gone zone. */
    public static final String HUE_STATE = """
        {"service":"hue","resources":{
          "bridge/home":{"reported":{"online":true},"desired":null,"pendingCommandId":null},
          "rooms/lounge":{"reported":{"id":"0123456789abcdef","online":true,"on":true,"brightness":60.0,
            "activeScene":"lounge_relax"},"desired":{"lighting":{"on":true,"brightness":35.0}},
            "pendingCommandId":"00000000-0000-4000-8000-000000000002"},
          "zones/bed_zone":{"reported":{"id":"fedcba9876543210","online":true,"on":false,"brightness":0.0,
            "activeScene":null},"desired":null,"pendingCommandId":null},
          "zones/guest_room":{"reported":{"id":"00112233445566ff","online":false,"gone":true},"desired":null,
            "pendingCommandId":null}
        }}
        """;

    /** hue-service's catalogue. */
    public static final String HUE_CATALOGUE = """
        {"rooms":[{"key":"lounge","id":"0123456789abcdef","name":"Lounge","lights":["lounge_lamp"],
            "pinned":false}],
         "zones":[{"key":"bed_zone","id":"fedcba9876543210","name":"Bed zone","lights":["bed_lamp"],"pinned":true}],
         "scenes":[{"key":"lounge_relax","id":"00112233445566ff","name":"Relax","group":"rooms/lounge","level":35.5,
            "pinned":false}],
         "lights":[{"key":"lounge_lamp","id":"ffeeddccbbaa9988","name":"Lounge lamp","rooms":["rooms/lounge"],
            "zones":[],"capabilities":["dimming"],"pinned":false}],"unresolved":[]}
        """;

    private Bodies() {
    }

    /**
     * Parses a body.
     *
     * @param text JSON text
     * @return the tree
     */
    public static JsonNode tree(String text) {
        return MAPPER.readTree(text);
    }
}
