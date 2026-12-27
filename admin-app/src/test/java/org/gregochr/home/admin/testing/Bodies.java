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
            "source":"radio","favourite":"radio_one","streamTitle":null,"art":"0f1e2d3c4b5a6978"},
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
            "pinned":true,"art":"0f1e2d3c4b5a6978"}],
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

    /** sonos-service's recent outcomes, newest first: a failure with a problem, a merged step and its survivor. */
    public static final String SONOS_COMMANDS = """
        {"commands":[
          {"commandId":"00000000-0000-4000-8000-0000000000a1","command":"play","status":"failed",
           "resource":"rooms/lounge","clientId":"deck","enqueuedAt":"2026-12-12T10:00:01Z",
           "startedAt":"2026-12-12T10:00:02Z","finishedAt":"2026-12-12T10:00:03Z",
           "problem":{"type":"urn:home-control:problem:device-offline","title":"Device offline",
             "status":503,"detail":"The speaker did not answer","reason":"connect-refused","failedStep":"play"}},
          {"commandId":"00000000-0000-4000-8000-0000000000a2","command":"volume-up","status":"merged",
           "intoCommandId":"00000000-0000-4000-8000-0000000000a3","resource":"rooms/bed1","clientId":"deck",
           "enqueuedAt":"2026-12-12T09:59:01Z","finishedAt":"2026-12-12T09:59:02Z"},
          {"commandId":"00000000-0000-4000-8000-0000000000a3","command":"volume-up","status":"succeeded",
           "resource":"rooms/bed1","clientId":"deck","enqueuedAt":"2026-12-12T09:59:02Z",
           "startedAt":"2026-12-12T09:59:02Z","finishedAt":"2026-12-12T09:59:03Z"}
        ]}
        """;

    /** hue-service's recent outcomes, newest first: a success, a superseded light change and a failed all-off. */
    public static final String HUE_COMMANDS = """
        {"commands":[
          {"commandId":"00000000-0000-4000-8000-0000000000b1","command":"on","status":"succeeded",
           "resource":"rooms/lounge","clientId":"cinelight","enqueuedAt":"2026-12-12T10:10:01Z",
           "startedAt":"2026-12-12T10:10:01Z","finishedAt":"2026-12-12T10:10:02Z"},
          {"commandId":"00000000-0000-4000-8000-0000000000b2","command":"light","status":"superseded",
           "intoCommandId":"00000000-0000-4000-8000-0000000000b1","resource":"rooms/lounge","clientId":"deck",
           "enqueuedAt":"2026-12-12T10:09:01Z","finishedAt":"2026-12-12T10:09:02Z"},
          {"commandId":"00000000-0000-4000-8000-0000000000b3","command":"all-off","status":"failed",
           "resource":"bridge/home","clientId":"deck","finishedAt":"2026-12-12T10:08:02Z",
           "problem":{"type":"urn:home-control:problem:device-error","title":"Device error","reason":"bridge-5xx"}}
        ]}
        """;

    /** Sonos's status resource with every field the health card shows, and a state with a command in flight. */
    public static final String SONOS_STATE_WITH_STATUS = """
        {"service":"sonos","resources":{
          "household/home":{"reported":{"online":true,"playersFound":3,"discovery":"ssdp","apiDisabled":false,
            "eventsSilent":true,"unresolved":["rooms/dup","favourites/x"]},"desired":null,"pendingCommandId":null},
          "rooms/lounge":{"reported":{"online":true},"desired":null,
            "pendingCommandId":"00000000-0000-4000-8000-0000000000c1"}
        }}
        """;

    /** Hue's status resource with every field the health card shows, and a state with a command in flight. */
    public static final String HUE_STATE_WITH_STATUS = """
        {"service":"hue","resources":{
          "bridge/home":{"reported":{"online":false,"tlsFailed":true,"keyRejected":false,"unresolved":[]},
            "desired":null,"pendingCommandId":null},
          "zones/bed_zone":{"reported":{"online":true},"desired":null,
            "pendingCommandId":"00000000-0000-4000-8000-0000000000c2"}
        }}
        """;

    /** music-service's state: a list that stands {@code ok}, with its two entries. */
    public static final String MUSIC_STATE = """
        {"service":"music","resources":{
          "library/home":{"reported":{"online":true,"list":"ok","problems":[],"entries":2},"desired":null},
          "entries/calm":{"reported":{"online":true,"name":"Calm"},"desired":null}
        }}
        """;

    /** music-service's catalogue: a station and a shuffled playlist (a made-up id), with search possible. */
    public static final String MUSIC_CATALOGUE = """
        {"entries":[
          {"key":"calm","id":"0123456789abcdef","name":"Calm",
           "item":{"provider":"global-player","type":"station","id":"global_svc_374"},"shuffle":null,"artist":null,
           "art":null},
          {"key":"dinner","id":"0123456789abcde0","name":"Dinner",
           "item":{"provider":"apple-music","type":"playlist","id":"pl.0123456789abcdef0123456789abcdef"},
           "shuffle":true,"artist":null,"art":null}
        ],"providers":[
          {"provider":"apple-music","types":["playlist","album","track"],"search":["album","track"]},
          {"provider":"global-player","types":["station"],"search":[]}]}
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
