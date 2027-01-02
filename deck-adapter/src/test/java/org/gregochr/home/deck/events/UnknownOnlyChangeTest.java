package org.gregochr.home.deck.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.gregochr.home.deck.deck.DeckLayout;
import org.gregochr.home.deck.deck.VariableFeed;
import org.gregochr.home.platform.client.follow.EventReader;
import org.gregochr.home.platform.client.follow.LinkState;
import org.gregochr.home.platform.client.follow.StreamEvent;
import org.gregochr.home.platform.client.follow.StreamHandler;
import org.gregochr.home.platform.client.testing.Envelopes;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * A change in which only {@code reported.unknown} differs changes nothing the deck shows (ADR-0045): from the event
 * through the mirror and {@link VariableFeed} to what is offered to the pusher, where nothing is merged or compared
 * yet, so a value blanked for an instant is seen. The members named are the ones the deck shows, and the last
 * {@code unknown} is left standing.
 */
class UnknownOnlyChangeTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String HUE_ROOM = "{\"online\":true,\"on\":true,\"brightness\":80.0,"
        + "\"activeScene\":\"lounge_relax\",\"snapshotAt\":null}";
    private static final String SPEAKER = "{\"online\":true,\"apiDisabled\":false,\"coordinator\":\"lounge\","
        + "\"members\":[\"lounge\"],\"playback\":\"PLAYING\",\"volume\":20,\"muted\":false,\"fixedVolume\":false,"
        + "\"track\":{\"title\":\"Song\",\"artist\":\"Band\"},\"streamTitle\":\"Stream\",\"favourite\":\"radio\","
        + "\"source\":\"radio\"}";
    private static final String LIBRARY = "{\"id\":\"l\",\"online\":true,\"list\":\"ok\",\"problems\":[],"
        + "\"entries\":1}";
    private static final String ENTRY = "{\"id\":\"e1\",\"online\":true,\"name\":\"Calm\",\"item\":{\"provider\":"
        + "\"global-player\",\"type\":\"station\",\"id\":\"global_svc_374\"},\"shuffle\":null,\"artist\":null,"
        + "\"art\":null}";

    private final ManualScheduler scheduler = new ManualScheduler();
    private final EnumMap<ServiceName, Mirror> mirrors = new EnumMap<>(ServiceName.class);
    private final EnumMap<ServiceName, MirrorFeed> feeds = new EnumMap<>(ServiceName.class);
    private final EnumMap<ServiceName, Long> seqs = new EnumMap<>(ServiceName.class);
    private final List<Map<String, String>> offers = new ArrayList<>();
    private VariableFeed feed;

    UnknownOnlyChangeTest() {
        scheduler.clock().coupleTicker(new ManualTicker());
        for (ServiceName service : ServiceName.values()) {
            Mirror mirror = new Mirror(service, 1_000, changed -> feed.mirrorChanged(changed));
            mirrors.put(service, mirror);
            feeds.put(service, new MirrorFeed(mirror, "deck"));
            seqs.put(service, 0L);
        }
        DeckLayout layout = DeckLayout.parse(new DeckLayout.Raw("http://127.0.0.1:8000", "http://127.0.0.1:8781",
            "http://127.0.0.1:8782", "deck", Duration.ofSeconds(60), Duration.ofSeconds(15), List.of("lounge"),
            List.of("lounge"), List.of(), List.of(), "http://127.0.0.1:8785", List.of("calm")));
        feed = new VariableFeed(layout, mirrors::get, service -> LinkState.OK, offers::add,
            new VariableFeed.Environment(scheduler.clock(), scheduler.clock().ticker(), scheduler));
    }

    /** As the follower hands it over: read, applied to the mirror, then the listener told. */
    private void apply(ServiceName service, String envelope) {
        StreamEvent event = new EventReader(service.wire()).read(envelope, "run1-" + seqs.get(service)).orElseThrow();
        Runnable announce = feeds.get(service).handle(event);
        assertThat(announce).as("taken").isNotSameAs(StreamHandler.NOTHING);
        announce.run();
    }

    private void snapshot(ServiceName service, Map<String, String> resources) {
        seqs.put(service, 1L);
        apply(service, Envelopes.snapshot(service.wire(), "run1", 1, resources.entrySet().stream()
            .map(entry -> Envelopes.resource(entry.getKey(), entry.getValue(), "null")).toArray(String[]::new)));
    }

    /** Applies one state event, and says which offered values differ from what was last shown. */
    private Map<String, String> changedBy(ServiceName service, String path, String reported,
            Map<String, String> shown) {
        int before = offers.size();
        long seq = seqs.merge(service, 1L, Long::sum);
        apply(service, Envelopes.state(service.wire(), "run1", seq, path, reported, "null"));
        Map<String, String> changed = new LinkedHashMap<>();
        offers.subList(before, offers.size()).forEach(offer -> offer.forEach((name, value) -> {
            if (!value.equals(shown.get(name))) {
                changed.put(name, value);
            }
        }));
        return changed;
    }

    private static String unknowing(String reported, String... members) {
        return reported.substring(0, reported.length() - 1) + ",\"unknown\":" + JSON.writeValueAsString(members)
            + "}";
    }

    private record Resource(ServiceName service, String path, String reported, String[] members) {
    }

    @Test
    void namingWhatTheDeckShowsAsUnknownChangesNothingItIsOffered() {
        List<Resource> resources = List.of(
            new Resource(ServiceName.SONOS, "household/home", Envelopes.SONOS_HOME, new String[] {"online"}),
            new Resource(ServiceName.SONOS, "rooms/lounge", SPEAKER, new String[] {"coordinator", "favourite",
                "fixedVolume", "item", "members", "muted", "online", "playback", "source", "streamTitle", "track",
                "volume"}),
            new Resource(ServiceName.HUE, "bridge/home", Envelopes.HUE_HOME, new String[] {"on", "online"}),
            new Resource(ServiceName.HUE, "rooms/lounge", HUE_ROOM, new String[] {"activeScene", "brightness",
                "on", "online"}),
            new Resource(ServiceName.MUSIC, "library/home", LIBRARY, new String[] {"list", "online"}),
            new Resource(ServiceName.MUSIC, "entries/calm", ENTRY, new String[] {"item", "name", "online",
                "shuffle"}));
        for (ServiceName service : ServiceName.values()) {
            Map<String, String> first = new LinkedHashMap<>();
            resources.stream().filter(resource -> resource.service() == service)
                .forEach(resource -> first.put(resource.path(), resource.reported()));
            snapshot(service, first);
        }
        Map<String, String> shown = new LinkedHashMap<>();
        offers.forEach(shown::putAll);
        assertThat(shown).containsEntry("sonos_room_lounge_volume", "20")
            .containsEntry("sonos_room_lounge_playing", "1").containsEntry("hue_room_lounge_on", "1")
            .containsEntry("hue_room_lounge_brightness", "80").containsEntry("music_calm_name", "Calm");

        for (Resource resource : resources) {
            // unknown appears, shrinks, grows again and is left standing
            for (String[] named : List.of(resource.members(), new String[] {resource.members()[0]},
                    resource.members())) {
                assertThat(changedBy(resource.service(), resource.path(),
                    unknowing(resource.reported(), named), shown)).as(resource.service() + " " + resource.path())
                    .isEmpty();
            }
        }

        assertThat(changedBy(ServiceName.SONOS, "rooms/lounge",
            unknowing(SPEAKER.replace("\"volume\":20", "\"volume\":21"), "volume"), shown))
            .containsExactly(Map.entry("sonos_room_lounge_volume", "21"));
        assertThat(changedBy(ServiceName.HUE, "rooms/lounge",
            unknowing(HUE_ROOM.replace("80.0", "70.0"), "brightness"), shown))
            .containsExactly(Map.entry("hue_room_lounge_brightness", "70"));
        assertThat(changedBy(ServiceName.MUSIC, "entries/calm",
            unknowing(ENTRY.replace("Calm", "Dinner"), "name"), shown))
            .containsExactly(Map.entry("music_calm_name", "Dinner"));
    }
}
