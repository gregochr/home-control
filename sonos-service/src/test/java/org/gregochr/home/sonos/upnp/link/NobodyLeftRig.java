package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Losses;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.room.FavouritesCache;
import org.gregochr.home.sonos.room.HomeState;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.room.StateLock;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSsdpChannel;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.ZoneXml;

/**
 * The whole link over three fake speakers, with eventing off unless asked for, driven by what they answer and by the
 * clock. With eventing on each speaker grants every subscription and sends its first event, as a real one does. The
 * link handles an event on the listener's own thread, after the answer to it, so what follows from events is waited
 * for.
 */
final class NobodyLeftRig implements AutoCloseable {

    private static final String[] ACTIONS = {"GetHouseholdID", "GetZoneGroupState", "GetTransportInfo",
        "GetPositionInfo", "GetMediaInfo", "GetVolume", "GetMute", "GetOutputFixed", "Browse"};
    private static final String[] ROOMS = {"lounge", "kitchen", "office"};

    final ManualClock clock = new ManualClock();
    final ManualScheduler scheduler = new ManualScheduler(clock);
    final FakeSsdpChannel channel = new FakeSsdpChannel(clock);
    final RecordingReports sink = new RecordingReports();
    /** Every loss of the household's grouping or favourites the listeners were told. */
    final List<Losses> household = new CopyOnWriteArrayList<>();
    final List<FakeSpeaker> speakers = IntStream.range(0, 3).mapToObj(n -> FakeSpeaker.start()).toList();
    /** The speakers' numbers, the one the link takes for its anchor first. */
    final List<Integer> numbers = IntStream.rangeClosed(1, 3).boxed()
        .sorted(Comparator.comparing(number -> FakeIds.player(number).hashed())).toList();
    final SonosLink link;
    private final boolean events;
    /** The subscriptions whose first event has been sent, by callback. */
    private final Set<String> greeted = new HashSet<>();

    NobodyLeftRig() {
        this(false);
    }

    private NobodyLeftRig(boolean events) {
        this(rig -> rig.numbers.forEach(rig::answers), TestTimings.of(TestPatience.SOCKET, Duration.ofSeconds(2),
            Duration.ofSeconds(1), Duration.ofMinutes(5)), events);
        if (events) {
            awaitTheHousehold();
        }
        assertThat(named()).isEmpty();
    }

    private void awaitTheHousehold() {
        Eventually.await("the household to be heard", () -> named().isEmpty());
    }

    static NobodyLeftRig withEvents() {
        return new NobodyLeftRig(true);
    }

    /** A link over speakers that say from the start what {@code script} gives them to say. */
    NobodyLeftRig(Consumer<NobodyLeftRig> script, LinkTimings timings) {
        this(script, timings, false);
    }

    private NobodyLeftRig(Consumer<NobodyLeftRig> script, LinkTimings timings, boolean events) {
        this.events = events;
        script.accept(this);
        if (events) {
            numbers.forEach(number -> LossSpeaker.grants(speaker(number), "uuid:FAKE-SID-" + number));
        }
        LossSpeaker.found(speaker(1), channel);
        List<Integer> ports = speakers.stream().map(speaker -> speaker.address().getPort()).toList();
        LinkSettings settings = new LinkSettings("",
            Optional.of(InetAddress.getLoopbackAddress()).filter(address -> events), target -> Optional.empty(),
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), List.of(), timings,
            TestPatience.SOCKET, Optional.empty());
        link = SonosLink.create(settings, new LinkClocks(clock, clock.ticker()), scheduler, Runnable::run, channel,
            new SpeakerAddresses(), address -> ports.contains(address.getPort()));
        RoomStates states = new RoomStates(link.transport(), sink,
            TestSettings.pinned(Map.of(), Map.of()), StateLock.plain());
        link.transport().addListener(states);
        link.transport().addListener(new FavouritesCache(Runnable::run, link.transport()::favourites,
            clock.ticker(), TestPatience.SOCKET,
            () -> states.favourites().reading(link::favouritesLive, link::favouritesRead)));
        link.transport().addListener(new DeviceListener() {
            @Override
            public void topologyChanged(Topology topology) {
            }

            @Override
            public void lost(Losses losses) {
                if (losses.topology() || losses.favourites()) {
                    household.add(losses);
                }
            }
        });
        states.start();
        link.start();
        pass(Duration.ofSeconds(30));
        assertThat(link.transport().household().eventingOff()).isNotEqualTo(events);
    }

    @Override
    public void close() {
        link.close();
        speakers.forEach(FakeSpeaker::close);
    }

    FakeSpeaker speaker(int number) {
        return speakers.get(number - 1);
    }

    void answers(int number) {
        LossSpeaker.answers(speaker(number), "1", 20);
        Map<Integer, Integer> ports = IntStream.rangeClosed(1, 3).boxed()
            .collect(Collectors.toMap(n -> n, n -> speaker(n).address().getPort()));
        speaker(number).answer("GetZoneGroupState", ZoneXml.answer(ports, 1, 2, 3));
        speaker(number).answer("GetHouseholdID", SoapAnswers.response("GetHouseholdID", "DeviceProperties",
            "<CurrentHouseholdID>" + FakeIds.HOUSEHOLD_1 + "</CurrentHouseholdID>"));
    }

    /**
     * The speaker names the household and its grouping, as it does to a search, and says {@code otherwise} to every
     * other call: no check of it succeeds.
     */
    void onlyFound(int number, FakeSpeaker.Reply otherwise) {
        answers(number);
        for (String action : ACTIONS) {
            if (!"GetHouseholdID".equals(action) && !"GetZoneGroupState".equals(action)) {
                speaker(number).always(action, otherwise);
            }
        }
    }

    void says(int number, Consumer<String> each) {
        for (String action : ACTIONS) {
            each.accept(action);
        }
    }

    void goes(int number) {
        says(number, action -> speaker(number).always(action, new FakeSpeaker.Reset()));
        pass(Duration.ofSeconds(30));
    }

    void refuses(int number) {
        says(number, action -> speaker(number).fail(action, 403, ""));
        pass(Duration.ofSeconds(30));
    }

    /** The speaker answers again; with eventing on, this returns once the household is heard of it. */
    void comesBack(int number) {
        answers(number);
        pass(Duration.ofSeconds(30));
        if (events) {
            awaitTheHousehold();
        }
    }

    void pass(Duration time) {
        for (long second = 0; second < time.toSeconds(); second++) {
            scheduler.advance(Duration.ofSeconds(1));
            if (events) {
                numbers.forEach(this::greets);
            }
        }
    }

    /** The speaker sends the first event of each subscription made of it since it was last looked at. */
    private void greets(int number) {
        for (FakeSpeaker.Recorded request : speaker(number).requests()) {
            String callback = request.headers().get("callback");
            if (request.method().equals("SUBSCRIBE") && callback != null && greeted.add(callback)) {
                Set<EventService> asked = EnumSet.noneOf(EventService.class);
                Arrays.stream(EventService.values())
                    .filter(service -> request.path().equals(GenaClient.path(service))).forEach(asked::add);
                LossSpeaker.sendsFirstEvents(speaker(number), link.eventPort(), "uuid:FAKE-SID-" + number, "1", 20,
                    asked);
            }
        }
    }

    long asks(int number, String action) {
        return speaker(number).requests().stream()
            .filter(request -> request.soapAction() != null && request.soapAction().contains("#" + action + "\""))
            .count();
    }

    HomeState home() {
        return (HomeState) sink.latest().get(SonosKinds.HOME);
    }

    RoomState room(String key) {
        return (RoomState) sink.latest().get(SonosKinds.room(ResourceKey.of(key)));
    }

    /** Which of the members that only the household's two sources tell are named unknown, here and in any room. */
    List<String> named() {
        List<String> names = new ArrayList<>(home().unknown().names());
        names.retainAll(List.of("playersFound", "unresolved"));
        for (String key : ROOMS) {
            room(key).unknown().names().stream().filter(name -> name.equals("coordinator") || name.equals("members"))
                .forEach(name -> names.add(key + " " + name));
        }
        return names;
    }

    List<Object> values() {
        List<Object> values = new ArrayList<>(List.of(home().playersFound(), home().unresolved()));
        for (String key : ROOMS) {
            values.add(room(key).coordinator());
            values.add(room(key).members());
        }
        return values;
    }

    long groupingAsks(int number) {
        return asks(number, "GetZoneGroupState");
    }
}
